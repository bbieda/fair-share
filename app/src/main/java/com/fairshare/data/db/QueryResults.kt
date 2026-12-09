package com.fairshare.data.db

/*
 * Read models returned by DAO queries. Field names must match the column
 * names/aliases in the SQL of FairShareDaos.kt.
 * Balances are in grosze: > 0 means others owe that person, < 0 means that person owes.
 */

data class GroupSummary(
    val id: Long,
    val name: String,
    val archived: Boolean,
    /** "Ty, Ania, Bartek" (null when the group has no members). */
    val memberNames: String?,
    val memberCount: Int,
    val expenseCount: Int,
    /** The phone owner's balance in this group. */
    val myBalance: Long,
)

data class MemberBalance(
    val userId: Long,
    val name: String,
    val isMe: Boolean,
    /** Paid minus owed inside one group. */
    val balance: Long,
    /** Shared with the server: orders ties the same way on every phone ([com.fairshare.data.model.DebtSimplifier]). */
    val uid: String = "",
    /** False for someone added by name: then any member can rename them. */
    val hasAccount: Boolean = false,
)

/** One member of one group with their balance there; all groups at once, for simplifying debts per group. */
data class GroupMemberBalance(
    val groupId: Long,
    val groupName: String,
    val userId: Long,
    val uid: String,
    val name: String,
    val isMe: Boolean,
    val paymentDetails: String?,
    val hasAccount: Boolean,
    /** Paid minus owed inside this group. */
    val balance: Long,
)

data class ExpenseListRow(
    val id: Long,
    val description: String,
    val category: String?,
    val amount: Long,
    /** LocalDate.toEpochDay() */
    val date: Long,
    val payerId: Long,
    val payerName: String,
    val payerIsMe: Boolean,
    /** What the phone owner owes of this expense (0 when not a participant). */
    val myShare: Long,
    val participantCount: Int,
    val isSettlement: Boolean = false,
    /** Receipt items stored with the expense; 0 unless it was split by items. */
    val itemCount: Int = 0,
    /** Local ids of the people with a share, comma-separated ("3,7"), for filtering by person. */
    val shareUserIds: String? = null,
    /** A repayment waiting for this person's confirmation: it does not count yet. */
    val awaitingUserId: Long? = null,
    val awaitingName: String? = null,
    val awaitingIsMe: Boolean = false,
)

/** A repayment waiting for the other side's confirmation: [payerId] says they paid [receiverId] [amount]. */
data class PendingSettlementRow(
    val expenseId: Long,
    val groupId: Long,
    val groupName: String,
    val amount: Long,
    val payerId: Long,
    val payerName: String,
    val receiverId: Long,
    val receiverName: String,
    /** Who has to confirm it: the side that did not record it. */
    val awaitingUserId: Long,
    val createdAt: Long,
)

/** A profile photo on this phone ([UserEntity.photoUri]). */
data class UserPhoto(
    val userId: Long,
    val photoUri: String,
)

/** One participant's part of an expense, for the details dialog. */
data class ExpenseShareRow(
    val userId: Long,
    val name: String,
    val isMe: Boolean,
    /** What this person owes of the expense, in grosze. */
    val amount: Long,
    /** How many receipt items this person shares (0 when the expense was not split by items). */
    val itemCount: Int,
)

/** One receipt item of an expense split by items, for the details dialog. */
data class ExpenseItemRow(
    val id: Long,
    val name: String,
    val price: Long,
    /** "Ty, Ania" (null when nobody, which saving does not allow). */
    val sharedBy: String?,
    val sharerCount: Int,
    /** The phone owner's part of this item (0 when they do not share it). */
    val myAmount: Long,
    /** [com.fairshare.data.model.ItemCategory] key, null when unknown. */
    val category: String? = null,
)

/** My part of the receipt items with one name in a period, for the spending summary. */
data class ItemTotal(
    val name: String,
    val category: String?,
    val total: Long,
    /** How many times it was bought. */
    val count: Int,
)

/** Spending of one group in a period and my share of it, for the spending summary. */
data class GroupTotal(
    val groupName: String,
    val total: Long,
    val mine: Long,
    val count: Int,
)

/**
 * What the phone owner pays one person or gets from them inside one group, after the group's debts were simplified
 * ([com.fairshare.data.model.DebtSimplifier]). > 0: they owe me.
 */
data class SettlementLine(
    val userId: Long,
    val name: String,
    val groupId: Long,
    val groupName: String,
    val balance: Long,
    /** How the other person wants to be paid (account number, BLIK...). */
    val paymentDetails: String? = null,
    /** True when the person uses the app: then they set their payment details themselves. */
    val hasAccount: Boolean = false,
    /** Part of [balance] already recorded as paid and waiting for the other side's confirmation. */
    val pending: Long = 0,
) {
    /** What can still be recorded as paid: the balance minus what waits for confirmation. */
    val left: Long get() = (kotlin.math.abs(balance) - pending).coerceAtLeast(0)
}

/** Spending on one day, in grosze. date is LocalDate.toEpochDay(). */
data class DayTotal(
    val date: Long,
    val total: Long,
)

/** One expense flattened for CSV export. shares is "Name:grosze|Name:grosze". */
data class ExpenseExportRow(
    val date: Long,
    val groupName: String,
    val description: String,
    val category: String?,
    val payerName: String,
    val amount: Long,
    val isSettlement: Boolean,
    val shares: String?,
)

/** Net balance between the phone owner and one other person, across all groups. */
data class PersonBalance(
    val userId: Long,
    val name: String,
    /** > 0: they owe me, < 0: I owe them. */
    val balance: Long,
    val groupNames: String?,
)

data class CategoryTotal(
    /** ExpenseCategory name or null. */
    val category: String?,
    val total: Long,
)

/** One activity log row together with the name of its group. */
data class ActivityItem(
    val id: Long,
    val groupId: Long?,
    val groupName: String?,
    val actionType: String,
    val description: String,
    val seen: Boolean,
    val involvesMe: Boolean,
    val timestamp: Long,
)

data class IdUid(
    val id: Long,
    val uid: String,
)
