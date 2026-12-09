package com.fairshare.data

import android.util.Base64
import androidx.room.withTransaction
import com.fairshare.data.db.ActivityItem
import com.fairshare.data.db.ActivityLogEntity
import com.fairshare.data.db.CategoryTotal
import com.fairshare.data.db.DayTotal
import com.fairshare.data.db.ExpenseEntity
import com.fairshare.data.db.ExpenseItemEntity
import com.fairshare.data.db.ExpenseItemRow
import com.fairshare.data.db.ExpenseItemShareEntity
import com.fairshare.data.db.ExpenseListRow
import com.fairshare.data.db.ExpenseShareEntity
import com.fairshare.data.db.ExpenseShareRow
import com.fairshare.data.db.FairShareDatabase
import com.fairshare.data.db.GroupEntity
import com.fairshare.data.db.GroupMemberBalance
import com.fairshare.data.db.GroupMemberEntity
import com.fairshare.data.db.GroupSummary
import com.fairshare.data.db.MemberBalance
import com.fairshare.data.db.PendingSettlementRow
import com.fairshare.data.db.PersonBalance
import com.fairshare.data.db.SettlementLine
import com.fairshare.data.db.UserEntity
import com.fairshare.data.model.DebtSimplifier
import com.fairshare.data.model.ExpenseCategory
import com.fairshare.data.model.InviteCodes
import com.fairshare.data.model.Money
import com.fairshare.data.model.NetBalance
import com.fairshare.data.model.Transfer
import com.fairshare.data.sync.Ops
import com.fairshare.data.sync.enqueue
import com.fairshare.data.sync.json
import com.fairshare.data.sync.jsonArray
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlin.math.abs

/**
 * One receipt item of an expense split by items: [shares] says who pays how much of it (user id -> grosze),
 * and sums to [price]. See [com.fairshare.data.model.ItemSplit].
 */
data class ExpenseItemInput(
    val name: String,
    val price: Long,
    val shares: Map<Long, Long>,
    /** [com.fairshare.data.model.ItemCategory] key from the item-name model, null when not known. */
    val category: String? = null,
)

/** Who pays whom in one group after simplifying its debts; the same plan on every phone of the group. */
fun List<MemberBalance>.simplifiedTransfers(): List<Transfer> =
    DebtSimplifier.transfers(map { NetBalance(it.userId, it.uid, it.balance) })

/** A repayment waiting for confirmation, as the phone owner sees it. */
data class PendingSettlement(
    val row: PendingSettlementRow,
    /** I have to confirm or reject it (the other side recorded it). */
    val awaitsMe: Boolean,
    /** I am the one who paid (otherwise I am the one who received the money). */
    val iPaid: Boolean,
) {
    /** The other side: the one who paid when I received it, and the other way round. */
    val otherName: String get() = if (iPaid) row.receiverName else row.payerName
}

/** Everything the details dialog shows about one expense beyond its list row. */
data class ExpenseDetails(
    val shares: List<ExpenseShareRow>,
    /** Empty unless the expense was split by items. */
    val items: List<ExpenseItemRow>,
)

/**
 * The only place the UI reads and writes data. Writes go to the local database at once (the app works offline)
 * and, in the same transaction, into the queue of changes for the server; [onLocalChange] then asks for a sync.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class FairShareRepository(
    private val db: FairShareDatabase,
    private val onLocalChange: () -> Unit = {},
) {
    private val users = db.userDao()
    private val groups = db.groupDao()
    private val expenses = db.expenseDao()
    private val activityLogs = db.activityLogDao()

    // ---------- Users & Profile ----------

    /** The logged-in person; emits once the account is on this phone (right after logging in). */
    val me: Flow<UserEntity> = users.observeMe().filterNotNull()
    private val meId: Flow<Long> = me.map { it.id }.distinctUntilChanged()
    val allUsers: Flow<List<UserEntity>> = users.observeAll()

    private suspend fun requireMe(): UserEntity = users.getMe() ?: throw IllegalStateException("Nie jesteś zalogowany")

    suspend fun requireMeId(): Long = requireMe().id

    suspend fun renameMe(name: String) {
        val clean = name.cleanName() ?: return
        updateProfile("Zmieniono imię na $clean") { it.copy(name = clean) }
    }

    suspend fun updatePaymentDetails(details: String) {
        updateProfile("Zaktualizowano dane do spłat") { it.copy(paymentDetails = details.trim().ifEmpty { null }) }
    }

    suspend fun updateCurrency(currency: String) {
        updateProfile("Zmieniono walutę na $currency") { it.copy(defaultCurrency = currency) }
    }

    private suspend fun updateProfile(logText: String, change: (UserEntity) -> UserEntity) {
        write {
            val updated = change(requireMe())
            users.update(updated)
            db.enqueue(
                Ops.UPDATE_PROFILE,
                json("name" to updated.name, "payment_details" to updated.paymentDetails, "default_currency" to updated.defaultCurrency),
            )
            logActivity("PROFILE_UPDATE", logText)
        }
    }

    /** The profile photo stays on this phone (it is not sent to the server). */
    /**
     * Sets or removes my profile photo ([photoUri]: the saved file, from [com.fairshare.ui.ProfilePhotos]). It goes
     * to the server too, so the people in my groups see it; the photo id stops this phone downloading it back.
     */
    suspend fun updatePhotoUri(photoUri: String?) {
        val photoId = photoUri?.let { UUID.randomUUID().toString() }
        val data = photoUri?.let { stored ->
            withContext(Dispatchers.IO) { Base64.encodeToString(File(stored.substringBefore('?')).readBytes(), Base64.NO_WRAP) }
        }
        write {
            val stored = photoUri?.let { "${it.substringBefore('?')}?v=$photoId" }
            users.update(requireMe().copy(photoUri = stored, remotePhotoId = photoId))
            db.enqueue(Ops.SET_PHOTO, json("photo_id" to photoId, "data" to data))
            logActivity("PROFILE_UPDATE", if (photoUri == null) "Usunięto zdjęcie profilowe" else "Zaktualizowano zdjęcie profilowe")
        }
    }

    /** Profile photos on this phone by person, for the avatars. */
    val photos: Flow<Map<Long, String>> = users.observePhotos().map { list -> list.associate { it.userId to it.photoUri } }

    /**
     * Payment details (account number, BLIK...) of a friend I have to pay back. Only for people without an
     * account: those with one set them in their own profile. Returns false when that is the case.
     */
    suspend fun updatePersonPaymentDetails(userId: Long, details: String): Boolean {
        val person = users.getById(userId) ?: return false
        if (person.isMe) {
            updatePaymentDetails(details)
            return true
        }
        if (person.hasAccount) return false
        val clean = details.trim().ifEmpty { null }
        write {
            users.setPaymentDetails(userId, clean)
            db.enqueue(Ops.UPDATE_PERSON, json("person_id" to person.uid, "payment_details" to clean))
        }
        return true
    }

    /**
     * Renames someone added by name (people with an account name themselves; the server refuses it for them).
     * The new name shows in every group the person is in, on every phone.
     */
    suspend fun renamePerson(groupId: Long, userId: Long, name: String) {
        val clean = name.cleanName() ?: return
        write {
            val person = users.getById(userId) ?: return@write
            if (person.isMe || person.hasAccount || person.name == clean) return@write
            users.update(person.copy(name = clean))
            db.enqueue(Ops.UPDATE_PERSON, json("person_id" to person.uid, "name" to clean))
            logActivity("RENAME_PERSON", "${person.name} to teraz $clean", groupId, involved = listOf(userId))
        }
    }

    // ---------- Activity Logs ----------

    val activityLogsList: Flow<List<ActivityLogEntity>> = activityLogs.observeAll()

    /** Activity log rows with the group name, newest first. */
    val activityItems: Flow<List<ActivityItem>> = activityLogs.observeItems()

    /**
     * Adds an entry to the feed; it goes to the server too, so the other members of [groupId] see it.
     * [involved]: local ids of the people it concerns (for "Dotyczy mnie"); null = only me.
     * Call inside [write].
     */
    private suspend fun logActivity(
        actionType: String,
        description: String,
        groupId: Long? = null,
        involved: Collection<Long>? = null,
    ) {
        val me = requireMe()
        val involvedIds = involved ?: listOf(me.id)
        val entry = ActivityLogEntity(
            groupId = groupId,
            actionType = actionType,
            description = description,
            seen = true,
            timestamp = System.currentTimeMillis(),
            involvesMe = groupId == null || me.id in involvedIds,
        )
        activityLogs.insert(entry)
        val involvedUids = users.getByIds(involvedIds).map { it.uid }
        db.enqueue(
            Ops.ADD_ACTIVITY,
            json(
                "id" to entry.uid,
                "group_id" to groupId?.let { groups.getGroup(it)?.uid },
                "type" to actionType,
                "description" to description,
                "involves" to jsonArray(involvedUids) { it },
                "created_at" to entry.timestamp,
            ),
        )
    }

    // ---------- Groups ----------

    val groupSummaries: Flow<List<GroupSummary>> = meId.flatMapLatest { groups.observeGroupSummaries(it) }

    fun observeGroup(groupId: Long): Flow<GroupEntity?> = groups.observeGroup(groupId)
    fun observeMembers(groupId: Long): Flow<List<UserEntity>> = groups.observeMembers(groupId)
    fun observeMemberBalances(groupId: Long): Flow<List<MemberBalance>> = groups.observeMemberBalances(groupId)

    suspend fun createGroup(name: String): Long {
        val clean = requireNotNull(name.cleanName()) { "Nazwa grupy nie może być pusta" }
        return write {
            val group = GroupEntity(name = clean, inviteCode = InviteCodes.generate())
            val groupId = groups.insert(group)
            groups.insertMember(GroupMemberEntity(groupId = groupId, userId = requireMeId()))
            db.enqueue(
                Ops.CREATE_GROUP,
                json("id" to group.uid, "name" to clean, "invite_code" to group.inviteCode, "created_at" to group.createdAt),
            )
            logActivity("CREATE_GROUP", "Utworzono grupę „$clean”", groupId)
            groupId
        }
    }

    /**
     * Adds a person by name. Someone with that name I already know (from another group) is reused; otherwise a
     * new person without an account is created, who can take over this entry when joining with the group code.
     */
    suspend fun addMemberByName(groupId: Long, name: String): Long {
        val clean = requireNotNull(name.cleanName()) { "Imię nie może być puste" }
        val known = users.findOtherByName(clean)
        if (known != null) {
            addMember(groupId, known.id)
            return known.id
        }
        return write {
            val group = requireNotNull(groups.getGroup(groupId)) { "Nie ma takiej grupy" }
            val person = UserEntity(name = clean)
            val userId = users.insert(person)
            groups.insertMember(GroupMemberEntity(groupId = groupId, userId = userId))
            db.enqueue(Ops.ADD_PERSON, json("group_id" to group.uid, "person_id" to person.uid, "name" to clean))
            logActivity("ADD_MEMBER", "Dodano $clean do grupy", groupId)
            userId
        }
    }

    suspend fun addMember(groupId: Long, userId: Long) {
        write {
            if (userId in groups.getMemberIds(groupId)) return@write
            val group = groups.getGroup(groupId) ?: return@write
            val person = users.getById(userId) ?: return@write
            groups.insertMember(GroupMemberEntity(groupId = groupId, userId = userId))
            db.enqueue(Ops.ADD_MEMBER, json("group_id" to group.uid, "person_id" to person.uid))
            logActivity("ADD_MEMBER", "Dodano ${person.name} do grupy", groupId)
        }
    }

    /**
     * Takes [userId] out of the group, or me: leaving it, and the group disappears from this phone. Only with a zero
     * balance in the group (the server checks it too), so nobody else's balance changes; their past expenses stay.
     * Returns false when the balance is not zero.
     */
    suspend fun removeMember(groupId: Long, userId: Long): Boolean = write {
        val group = groups.getGroup(groupId) ?: return@write true
        val person = users.getById(userId) ?: return@write true
        if (userId !in groups.getMemberIds(groupId)) return@write true
        if (groups.getMemberBalance(groupId, userId) != 0L) return@write false
        val leaving = person.isMe
        val description = if (leaving) "Opuszczenie grupy „${group.name}”" else "${person.name} nie należy już do grupy"
        // Not through logActivity: the server writes this entry (same uid) only when the removal goes through
        val entry = ActivityLogEntity(
            groupId = if (leaving) null else groupId,
            actionType = if (leaving) "LEAVE_GROUP" else "REMOVE_MEMBER",
            description = description,
            seen = true,
        )
        activityLogs.insert(entry)
        db.enqueue(
            Ops.REMOVE_MEMBER,
            json(
                "group_id" to group.uid,
                "person_id" to person.uid,
                "activity_id" to entry.uid,
                "description" to description,
                "created_at" to entry.timestamp,
            ),
        )
        if (leaving) groups.deleteGroup(groupId) else groups.deleteMember(groupId, userId)
        true
    }

    suspend fun findGroup(groupId: Long): GroupEntity? = groups.getGroup(groupId)

    suspend fun renameGroup(groupId: Long, name: String) {
        val clean = requireNotNull(name.cleanName()) { "Nazwa grupy nie może być pusta" }
        write {
            val group = groups.getGroup(groupId) ?: return@write
            saveGroup(group.copy(name = clean))
            logActivity("RENAME_GROUP", "Zmieniono nazwę grupy na „$clean”", groupId)
        }
    }

    suspend fun setArchived(groupId: Long, archived: Boolean) {
        write {
            val group = groups.getGroup(groupId) ?: return@write
            if (group.archived == archived) return@write
            saveGroup(group.copy(archived = archived))
            val action = if (archived) "Zarchiwizowano grupę „${group.name}”" else "Przywrócono grupę „${group.name}”"
            logActivity("ARCHIVE_GROUP", action, groupId)
        }
    }

    private suspend fun saveGroup(group: GroupEntity) {
        groups.update(group)
        db.enqueue(Ops.UPDATE_GROUP, json("id" to group.uid, "name" to group.name, "archived" to group.archived))
    }

    // ---------- Expenses & Settlements ----------

    fun observeGroupExpenses(groupId: Long): Flow<List<ExpenseListRow>> =
        meId.flatMapLatest { expenses.observeGroupExpenses(groupId, it) }

    /**
     * [shares] maps participant id to grosze. The values must be positive and sum to [amount].
     * [category] is an [ExpenseCategory] name or a custom label.
     * [items]: the receipt items when the expense is split by items; their shares must add up to [shares].
     */
    suspend fun addExpense(
        groupId: Long,
        payerId: Long,
        amount: Long,
        description: String,
        category: String?,
        date: LocalDate,
        shares: Map<Long, Long>,
        isSettlement: Boolean = false,
        items: List<ExpenseItemInput> = emptyList(),
        /** A repayment that counts only after this person confirms it ([settleUp]). */
        awaitingUserId: Long? = null,
    ): Long {
        require(amount > 0) { "Kwota musi być większa od zera" }
        require(shares.isNotEmpty()) { "Wybierz przynajmniej jedną osobę do podziału" }
        require(shares.values.all { it > 0 }) { "Udział każdej osoby musi być większy od zera" }
        require(shares.values.sum() == amount) { "Udziały muszą sumować się do kwoty wydatku" }
        if (items.isNotEmpty()) {
            require(items.all { it.shares.isNotEmpty() }) { "Każda pozycja musi mieć przypisaną osobę" }
            require(items.all { it.shares.values.sum() == it.price }) { "Udziały w pozycji muszą sumować się do jej ceny" }
            val perUser = mutableMapOf<Long, Long>()
            items.forEach { item -> item.shares.forEach { (userId, part) -> perUser[userId] = (perUser[userId] ?: 0L) + part } }
            require(perUser.filterValues { it != 0L } == shares) { "Pozycje muszą sumować się do udziałów osób" }
        }

        return write {
            val group = requireNotNull(groups.getGroup(groupId)) { "Nie ma takiej grupy" }
            val members = groups.getMemberIds(groupId).toSet()
            require(payerId in members) { "Płacący nie należy do grupy" }
            require(members.containsAll(shares.keys)) { "Ktoś z podziału nie należy do grupy" }

            val cleanCategory = category?.trim()?.ifEmpty { null }
            val cleanDesc = description.trim().ifEmpty {
                ExpenseCategory.fromKey(cleanCategory)?.label ?: cleanCategory ?: if (isSettlement) "Rozliczenie" else "Wydatek"
            }
            val expense = ExpenseEntity(
                groupId = groupId,
                payerId = payerId,
                amount = amount,
                description = cleanDesc,
                category = cleanCategory,
                date = date.toEpochDay(),
                isSettlement = isSettlement,
                awaitingUserId = awaitingUserId,
            )
            val expenseId = expenses.insertExpense(expense)
            expenses.insertShares(
                shares.map { (userId, share) -> ExpenseShareEntity(expenseId = expenseId, userId = userId, amount = share) }
            )
            val itemNames = items.map { it.name.trim().ifEmpty { "Pozycja" } }
            items.forEachIndexed { position, item ->
                val itemId = expenses.insertItem(
                    ExpenseItemEntity(
                        expenseId = expenseId,
                        name = itemNames[position],
                        price = item.price,
                        position = position,
                        category = item.category,
                    )
                )
                expenses.insertItemShares(
                    item.shares.map { (userId, part) -> ExpenseItemShareEntity(itemId = itemId, userId = userId, amount = part) }
                )
            }

            val uidOf = users.getByIds(members).associate { it.id to it.uid }
            fun sharesJson(map: Map<Long, Long>) = jsonArray(map.entries) { (userId, part) -> json("person_id" to uidOf.getValue(userId), "amount" to part) }
            db.enqueue(
                Ops.ADD_EXPENSE,
                json(
                    "id" to expense.uid,
                    "group_id" to group.uid,
                    "payer_id" to uidOf.getValue(payerId),
                    "amount" to amount,
                    "description" to cleanDesc,
                    "category" to cleanCategory,
                    "day" to expense.date,
                    "is_settlement" to isSettlement,
                    "awaiting_id" to awaitingUserId?.let { uidOf.getValue(it) },
                    "created_at" to expense.createdAt,
                    "shares" to sharesJson(shares),
                    "items" to jsonArray(items.indices) { position ->
                        json(
                            "name" to itemNames[position],
                            "price" to items[position].price,
                            "position" to position,
                            "category" to items[position].category,
                            "shares" to sharesJson(items[position].shares),
                        )
                    },
                ),
            )

            val action = if (isSettlement) "SETTLEMENT" else "ADD_EXPENSE"
            val payerName = users.getById(payerId)?.name ?: "Ktoś"
            val text = if (isSettlement) {
                val waiting = awaitingUserId?.let { users.getById(it)?.name }?.let { " · czeka na potwierdzenie: $it" }.orEmpty()
                "$cleanDesc · ${Money.formatPln(amount)}$waiting"
            } else {
                "Dodano wydatek „$cleanDesc” · $payerName zapłacił(a) ${Money.formatPln(amount)}"
            }
            logActivity(action, text, groupId, involved = shares.keys + payerId)
            expenseId
        }
    }

    /**
     * Records a repayment between me and [otherUserId] inside one group, following the group's simplified plan
     * ([simplifiedTransfers]): only a transfer that plan has between us, up to its amount minus what already
     * waits for confirmation. The balances are read again from the database, so a stale screen cannot record a
     * wrong amount. [amountGrosze] may be the full amount or a part of it.
     *
     * When the other person has an account, the repayment waits until they confirm it and does not change any
     * balance before that ([confirmSettlement], [rejectSettlement]). Someone without an account cannot confirm
     * anything, so then it counts at once. Returns true when it waits for confirmation.
     */
    suspend fun settleUp(groupId: Long, otherUserId: Long, amountGrosze: Long): Boolean {
        require(amountGrosze > 0) { "Kwota rozliczenia musi być większa od zera" }
        return write {
            val myId = requireMeId()
            val transfer = groups.getMemberBalances(groupId).simplifiedTransfers().firstOrNull {
                (it.fromUserId == myId && it.toUserId == otherUserId) || (it.fromUserId == otherUserId && it.toUserId == myId)
            }
            requireNotNull(transfer) { "Z tą osobą nie ma już nic do rozliczenia" }
            val iOweThem = transfer.fromUserId == myId
            val payerId = if (iOweThem) myId else otherUserId
            val shareUserId = if (iOweThem) otherUserId else myId
            val pending = expenses.getPendingSettlementSum(groupId, payerId, shareUserId)
            require(pending < transfer.amount) { "Cała kwota czeka już na potwierdzenie" }
            require(transfer.amount - pending >= amountGrosze) {
                "Kwota jest większa niż saldo w tej grupie (${Money.formatPln(pending)} czeka już na potwierdzenie)"
            }
            val other = users.getById(otherUserId)
            val otherName = other?.name ?: "osobę"
            val description = if (iOweThem) "Spłata dla $otherName" else "Spłata od $otherName"
            val awaiting = otherUserId.takeIf { other?.hasAccount == true }
            addExpense(
                groupId = groupId,
                payerId = payerId,
                amount = amountGrosze,
                description = description,
                category = null,
                date = LocalDate.now(),
                shares = mapOf(shareUserId to amountGrosze),
                isSettlement = true,
                awaitingUserId = awaiting,
            )
            awaiting != null
        }
    }

    /** Repayments waiting for confirmation in my groups: mine to answer and the ones I wait for. */
    val pendingSettlements: Flow<List<PendingSettlement>> =
        combine(expenses.observePendingSettlements(), meId) { rows, myId ->
            rows.filter { it.payerId == myId || it.receiverId == myId }
                .map { PendingSettlement(it, awaitsMe = it.awaitingUserId == myId, iPaid = it.payerId == myId) }
        }

    /** "Potwierdź": the other side's repayment counts from now on. */
    suspend fun confirmSettlement(expenseId: Long) = answerSettlement(expenseId, confirm = true)

    /** "Odrzuć": the money did not arrive; the repayment disappears and the balances stay as they were. */
    suspend fun rejectSettlement(expenseId: Long) = answerSettlement(expenseId, confirm = false)

    private suspend fun answerSettlement(expenseId: Long, confirm: Boolean) {
        write {
            val myId = requireMeId()
            val expense = expenses.getExpense(expenseId) ?: return@write
            if (!expense.isSettlement || expense.awaitingUserId != myId) return@write
            val receiverId = expenses.getShareUserIds(expenseId).firstOrNull() ?: return@write
            val otherName = users.getById(if (expense.payerId == myId) receiverId else expense.payerId)?.name ?: "Ktoś"
            val description = if (confirm) {
                "Potwierdzono spłatę od $otherName · ${Money.formatPln(expense.amount)}"
            } else {
                "Odrzucono spłatę od $otherName · ${Money.formatPln(expense.amount)}"
            }
            // Not through logActivity: the server writes this entry (same uid) only when the answer goes through
            val entry = ActivityLogEntity(
                groupId = expense.groupId,
                actionType = if (confirm) "SETTLEMENT_CONFIRMED" else "SETTLEMENT_REJECTED",
                description = description,
                seen = true,
            )
            activityLogs.insert(entry)
            db.enqueue(
                if (confirm) Ops.CONFIRM_SETTLEMENT else Ops.REJECT_SETTLEMENT,
                json(
                    "id" to expense.uid,
                    "activity_id" to entry.uid,
                    "description" to description,
                    "created_at" to entry.timestamp,
                ),
            )
            if (confirm) expenses.markConfirmed(expenseId) else expenses.deleteExpense(expenseId)
        }
    }

    /** Who owes what of one expense and, when it was split by items, its receipt items. */
    suspend fun expenseDetails(expenseId: Long): ExpenseDetails =
        ExpenseDetails(
            shares = expenses.getShareRows(expenseId),
            items = expenses.getItemRows(expenseId, requireMeId()),
        )

    suspend fun deleteExpense(expenseId: Long) {
        write {
            val expense = expenses.getExpense(expenseId) ?: return@write
            val involved = expenses.getShareUserIds(expenseId) + expense.payerId
            expenses.deleteExpense(expenseId)
            db.enqueue(Ops.DELETE_EXPENSE, json("id" to expense.uid))
            val what = if (expense.isSettlement) "spłatę" else "wydatek"
            logActivity("DELETE_EXPENSE", "Usunięto $what „${expense.description}”", expense.groupId, involved)
        }
    }

    suspend fun buildExpensesCsv(): String {
        val rows = expenses.exportRows()
        val header = "data;grupa;opis;kategoria;kto_placil;kwota;rozliczenie;udzialy"
        val body = rows.joinToString("\n") { row ->
            listOf(
                LocalDate.ofEpochDay(row.date).toString(),
                row.groupName,
                row.description,
                ExpenseCategory.labelOf(row.category),
                row.payerName,
                Money.formatInput(row.amount),
                if (row.isSettlement) "tak" else "nie",
                row.shares.orEmpty(),
            ).joinToString(";") { csvCell(it) }
        }
        return if (body.isEmpty()) header else "$header\n$body\n"
    }

    // ---------- Balances & Statistics ----------

    private val allMemberBalances: Flow<List<GroupMemberBalance>> = groups.observeAllMemberBalances()

    /**
     * What I pay and get back, per group and person, after simplifying each group's debts: in a group of three or
     * more I may pay someone I never shared an expense with, but there are fewer transfers.
     */
    /** Lines with what already waits for confirmation on each of them ([SettlementLine.pending]). */
    val settlementLines: Flow<List<SettlementLine>> =
        combine(allMemberBalances, pendingSettlements) { rows, pending ->
            settlementLinesOf(rows).map { line ->
                // balance < 0: I pay them, so my repayments to them wait; > 0: theirs to me
                val waiting = pending.filter { p ->
                    p.row.groupId == line.groupId &&
                        if (line.balance < 0) p.iPaid && p.row.receiverId == line.userId else !p.iPaid && p.row.payerId == line.userId
                }
                line.copy(pending = waiting.sumOf { it.row.amount })
            }
        }

    /** Everyone sharing a group with me and what we owe each other in total, following the same plan. */
    val personBalances: Flow<List<PersonBalance>> = allMemberBalances.map { rows ->
        val lines = settlementLinesOf(rows)
        rows.filter { !it.isMe }
            .groupBy { it.userId }
            .map { (userId, memberships) ->
                PersonBalance(
                    userId = userId,
                    name = memberships.first().name,
                    balance = lines.filter { it.userId == userId }.sumOf { it.balance },
                    groupNames = memberships.joinToString(", ") { it.groupName },
                )
            }
            .sortedWith(compareByDescending<PersonBalance> { abs(it.balance) }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    private fun settlementLinesOf(rows: List<GroupMemberBalance>): List<SettlementLine> =
        rows.groupBy { it.groupId }.values.flatMap { members ->
            val me = members.firstOrNull { it.isMe } ?: return@flatMap emptyList<SettlementLine>()
            val byId = members.associateBy { it.userId }
            DebtSimplifier.transfers(members.map { NetBalance(it.userId, it.uid, it.balance) })
                .filter { it.fromUserId == me.userId || it.toUserId == me.userId }
                .map { transfer ->
                    val other = byId.getValue(if (transfer.fromUserId == me.userId) transfer.toUserId else transfer.fromUserId)
                    SettlementLine(
                        userId = other.userId,
                        name = other.name,
                        groupId = other.groupId,
                        groupName = other.groupName,
                        balance = if (transfer.toUserId == me.userId) transfer.amount else -transfer.amount,
                        paymentDetails = other.paymentDetails,
                        hasAccount = other.hasAccount,
                    )
                }
        }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { line: SettlementLine -> line.name }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.groupName })

    fun observeMyCategoryTotals(month: YearMonth, groupId: Long = -1L): Flow<List<CategoryTotal>> =
        meId.flatMapLatest {
            expenses.observeMyCategoryTotals(it, month.atDay(1).toEpochDay(), month.atEndOfMonth().toEpochDay(), groupId)
        }

    fun observeAllCategoryTotals(month: YearMonth, groupId: Long = -1L): Flow<List<CategoryTotal>> =
        expenses.observeAllCategoryTotals(month.atDay(1).toEpochDay(), month.atEndOfMonth().toEpochDay(), groupId)

    fun observeMyShareByDay(fromDay: Long, toDay: Long, groupId: Long): Flow<List<DayTotal>> =
        meId.flatMapLatest { expenses.observeMyShareByDay(it, fromDay, toDay, groupId) }

    fun observeAllSpendingByDay(fromDay: Long, toDay: Long, groupId: Long): Flow<List<DayTotal>> =
        expenses.observeAllSpendingByDay(fromDay, toDay, groupId)

    suspend fun markActivitySeen(id: Long) = activityLogs.markSeen(id)

    /**
     * Deletes entries from the activity list on this phone only: the others keep theirs. The rows stay hidden,
     * so a full sync does not bring them back.
     */
    suspend fun hideActivity(ids: List<Long>) {
        if (ids.isNotEmpty()) activityLogs.hide(ids)
    }

    /** Puts deleted entries back on the list: [ids], or every deleted entry when null. */
    suspend fun restoreActivity(ids: List<Long>? = null) {
        if (ids == null) activityLogs.unhideAll() else if (ids.isNotEmpty()) activityLogs.unhide(ids)
    }

    /** How many entries were deleted from the list (they can be restored). */
    val hiddenActivityCount: Flow<Int> = activityLogs.observeHiddenCount()

    suspend fun markAllActivitySeen() = activityLogs.markAllSeen()

    val unreadActivityCount: Flow<Int> = activityLogs.observeUnreadCount()

    /** A local change and its queue entry in one transaction, then a sync in the background. */
    private suspend fun <T> write(block: suspend () -> T): T {
        val result = db.withTransaction { block() }
        onLocalChange()
        return result
    }

    private fun String.cleanName(): String? = trim().replace(Regex("\\s+"), " ").takeIf { it.isNotEmpty() }

    private fun csvCell(value: String): String {
        val escaped = value.replace("\"", "\"\"")
        return if (escaped.any { it == ';' || it == '"' || it == '\n' || it == '\r' }) "\"$escaped\"" else escaped
    }
}
