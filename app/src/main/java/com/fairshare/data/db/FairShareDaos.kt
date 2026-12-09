package com.fairshare.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface UserDao {
    @Insert
    suspend fun insert(user: UserEntity): Long

    @Update
    suspend fun update(user: UserEntity)

    @Query("SELECT * FROM users WHERE isMe = 1 LIMIT 1")
    suspend fun getMe(): UserEntity?

    @Query("SELECT * FROM users WHERE isMe = 1 LIMIT 1")
    fun observeMe(): Flow<UserEntity?>

    /**
     * People in at least one of my groups. Someone added by name who later joined with an account stays on the
     * phone without a group; they are left out, so nobody adds that stale entry again.
     */
    @Query(
        """
        SELECT * FROM users u
        WHERE u.isMe = 1 OR EXISTS (SELECT 1 FROM group_members m WHERE m.userId = u.id)
        ORDER BY u.isMe DESC, u.name COLLATE NOCASE
        """
    )
    fun observeAll(): Flow<List<UserEntity>>

    @Query(
        """
        SELECT * FROM users u
        WHERE u.isMe = 0 AND u.name = :name COLLATE NOCASE
          AND EXISTS (SELECT 1 FROM group_members m WHERE m.userId = u.id)
        LIMIT 1
        """
    )
    suspend fun findOtherByName(name: String): UserEntity?

    @Query("SELECT * FROM users WHERE id = :id")
    suspend fun getById(id: Long): UserEntity?

    @Query("UPDATE users SET paymentDetails = :details WHERE id = :userId")
    suspend fun setPaymentDetails(userId: Long, details: String?)

    @Query("SELECT * FROM users WHERE uid = :uid")
    suspend fun getByUid(uid: String): UserEntity?

    @Query("SELECT * FROM users WHERE id IN (:ids)")
    suspend fun getByIds(ids: Collection<Long>): List<UserEntity>

    /** People whose photo on the server is not the one on this phone yet (new, changed or never downloaded). */
    @Query(
        """
        SELECT * FROM users
        WHERE remotePhotoId IS NOT NULL AND (photoUri IS NULL OR photoUri NOT LIKE '%?v=' || remotePhotoId)
        """
    )
    suspend fun getPhotosToDownload(): List<UserEntity>

    /** Profile photos on this phone, for the avatars of other people. */
    @Query("SELECT id AS userId, photoUri AS photoUri FROM users WHERE photoUri IS NOT NULL")
    fun observePhotos(): Flow<List<UserPhoto>>
}

/**
 * Members of one group with what each paid minus what each owes there (> 0: the others owe them).
 * Here and in every balance below, a repayment waiting for confirmation (awaitingUserId) does not count yet.
 */
private const val MEMBER_BALANCES = """
    SELECT u.id AS userId, u.name AS name, u.isMe AS isMe, u.uid AS uid, u.hasAccount AS hasAccount,
        COALESCE((SELECT SUM(e.amount) FROM expenses e
            WHERE e.groupId = :groupId AND e.payerId = u.id AND e.awaitingUserId IS NULL), 0)
        - COALESCE((SELECT SUM(s.amount) FROM expense_shares s
            INNER JOIN expenses e ON e.id = s.expenseId
            WHERE e.groupId = :groupId AND s.userId = u.id AND e.awaitingUserId IS NULL), 0) AS balance
    FROM users u
    INNER JOIN group_members m ON m.userId = u.id
    WHERE m.groupId = :groupId
    ORDER BY u.isMe DESC, u.name COLLATE NOCASE
"""

@Dao
interface GroupDao {
    @Insert
    suspend fun insert(group: GroupEntity): Long

    @Update
    suspend fun update(group: GroupEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMember(member: GroupMemberEntity)

    @Query("SELECT * FROM friend_groups WHERE id = :groupId")
    fun observeGroup(groupId: Long): Flow<GroupEntity?>

    @Query("SELECT * FROM friend_groups WHERE id = :groupId")
    suspend fun getGroup(groupId: Long): GroupEntity?

    @Query(
        """
        SELECT g.id AS id, g.name AS name, g.archived AS archived,
            (SELECT GROUP_CONCAT(u.name, ', ') FROM users u
                INNER JOIN group_members m ON m.userId = u.id
                WHERE m.groupId = g.id) AS memberNames,
            (SELECT COUNT(*) FROM group_members m WHERE m.groupId = g.id) AS memberCount,
            (SELECT COUNT(*) FROM expenses e WHERE e.groupId = g.id) AS expenseCount,
            COALESCE((SELECT SUM(e.amount) FROM expenses e
                WHERE e.groupId = g.id AND e.payerId = :meId AND e.awaitingUserId IS NULL), 0)
            - COALESCE((SELECT SUM(s.amount) FROM expense_shares s
                INNER JOIN expenses e ON e.id = s.expenseId
                WHERE e.groupId = g.id AND s.userId = :meId AND e.awaitingUserId IS NULL), 0) AS myBalance
        FROM friend_groups g
        ORDER BY g.archived, g.createdAt DESC
        """
    )
    fun observeGroupSummaries(meId: Long): Flow<List<GroupSummary>>

    @Query(
        """
        SELECT u.* FROM users u
        INNER JOIN group_members m ON m.userId = u.id
        WHERE m.groupId = :groupId
        ORDER BY u.isMe DESC, u.name COLLATE NOCASE
        """
    )
    fun observeMembers(groupId: Long): Flow<List<UserEntity>>

    @Query("SELECT userId FROM group_members WHERE groupId = :groupId")
    suspend fun getMemberIds(groupId: Long): List<Long>

    @Query("SELECT * FROM friend_groups WHERE uid = :uid")
    suspend fun getByUid(uid: String): GroupEntity?

    @Query("DELETE FROM group_members WHERE groupId = :groupId AND userId = :userId")
    suspend fun deleteMember(groupId: Long, userId: Long)

    /** What [userId] paid in the group minus their shares in it, in grosze: > 0 the others owe them. */
    @Query(
        """
        SELECT COALESCE((SELECT SUM(e.amount) FROM expenses e
                WHERE e.groupId = :groupId AND e.payerId = :userId AND e.awaitingUserId IS NULL), 0)
            - COALESCE((SELECT SUM(s.amount) FROM expense_shares s
                INNER JOIN expenses e ON e.id = s.expenseId
                WHERE e.groupId = :groupId AND s.userId = :userId AND e.awaitingUserId IS NULL), 0)
        """
    )
    suspend fun getMemberBalance(groupId: Long, userId: Long): Long

    @Query("SELECT * FROM friend_groups")
    suspend fun getAll(): List<GroupEntity>

    @Query("SELECT * FROM group_members")
    suspend fun getAllMembers(): List<GroupMemberEntity>

    @Query("DELETE FROM friend_groups WHERE id = :groupId")
    suspend fun deleteGroup(groupId: Long)

    @Query(MEMBER_BALANCES)
    fun observeMemberBalances(groupId: Long): Flow<List<MemberBalance>>

    @Query(MEMBER_BALANCES)
    suspend fun getMemberBalances(groupId: Long): List<MemberBalance>

    /** Every member of every group on this phone (all of them are mine) with their balance in that group. */
    @Query(
        """
        SELECT g.id AS groupId, g.name AS groupName, u.id AS userId, u.uid AS uid, u.name AS name, u.isMe AS isMe,
            u.paymentDetails AS paymentDetails, u.hasAccount AS hasAccount,
            COALESCE((SELECT SUM(e.amount) FROM expenses e
                WHERE e.groupId = g.id AND e.payerId = u.id AND e.awaitingUserId IS NULL), 0)
            - COALESCE((SELECT SUM(s.amount) FROM expense_shares s
                INNER JOIN expenses e ON e.id = s.expenseId
                WHERE e.groupId = g.id AND s.userId = u.id AND e.awaitingUserId IS NULL), 0) AS balance
        FROM friend_groups g
        INNER JOIN group_members m ON m.groupId = g.id
        INNER JOIN users u ON u.id = m.userId
        ORDER BY g.id
        """
    )
    fun observeAllMemberBalances(): Flow<List<GroupMemberBalance>>
}

@Dao
interface ExpenseDao {
    @Insert
    suspend fun insertExpense(expense: ExpenseEntity): Long

    @Insert
    suspend fun insertShares(shares: List<ExpenseShareEntity>)

    @Insert
    suspend fun insertItem(item: ExpenseItemEntity): Long

    @Insert
    suspend fun insertItemShares(shares: List<ExpenseItemShareEntity>)

    /** Who owes how much of one expense, the phone owner first. */
    @Query(
        """
        SELECT u.id AS userId, u.name AS name, u.isMe AS isMe, s.amount AS amount,
            (SELECT COUNT(*) FROM expense_item_shares x
                INNER JOIN expense_items i ON i.id = x.itemId
                WHERE i.expenseId = s.expenseId AND x.userId = u.id) AS itemCount
        FROM expense_shares s
        INNER JOIN users u ON u.id = s.userId
        WHERE s.expenseId = :expenseId
        ORDER BY u.isMe DESC, u.name COLLATE NOCASE
        """
    )
    suspend fun getShareRows(expenseId: Long): List<ExpenseShareRow>

    /** Receipt items of one expense in receipt order, with who shares each. */
    @Query(
        """
        SELECT i.id AS id, i.name AS name, i.price AS price, i.category AS category,
            (SELECT GROUP_CONCAT(CASE WHEN u.isMe = 1 THEN 'Ty' ELSE u.name END, ', ')
                FROM expense_item_shares x
                INNER JOIN users u ON u.id = x.userId
                WHERE x.itemId = i.id) AS sharedBy,
            (SELECT COUNT(*) FROM expense_item_shares x WHERE x.itemId = i.id) AS sharerCount,
            COALESCE((SELECT x.amount FROM expense_item_shares x
                WHERE x.itemId = i.id AND x.userId = :meId), 0) AS myAmount
        FROM expense_items i
        WHERE i.expenseId = :expenseId
        ORDER BY i.position, i.id
        """
    )
    suspend fun getItemRows(expenseId: Long, meId: Long): List<ExpenseItemRow>

    @Query("SELECT * FROM expenses WHERE id = :expenseId")
    suspend fun getExpense(expenseId: Long): ExpenseEntity?

    @Query("SELECT * FROM expenses WHERE uid = :uid")
    suspend fun getByUid(uid: String): ExpenseEntity?

    @Update
    suspend fun updateExpense(expense: ExpenseEntity)

    @Query("DELETE FROM expense_shares WHERE expenseId = :expenseId")
    suspend fun deleteShares(expenseId: Long)

    @Query("DELETE FROM expense_items WHERE expenseId = :expenseId")
    suspend fun deleteItems(expenseId: Long)

    @Query("SELECT id, uid FROM expenses")
    suspend fun getAllIds(): List<IdUid>

    @Query("DELETE FROM expenses WHERE id = :expenseId")
    suspend fun deleteExpense(expenseId: Long)

    @Query("SELECT userId FROM expense_shares WHERE expenseId = :expenseId")
    suspend fun getShareUserIds(expenseId: Long): List<Long>

    /** Repayments waiting for the other side's confirmation, newest first. One share each: the receiver. */
    @Query(
        """
        SELECT e.id AS expenseId, e.groupId AS groupId, g.name AS groupName, e.amount AS amount,
            e.payerId AS payerId, p.name AS payerName, s.userId AS receiverId, r.name AS receiverName,
            e.awaitingUserId AS awaitingUserId, e.createdAt AS createdAt
        FROM expenses e
        INNER JOIN friend_groups g ON g.id = e.groupId
        INNER JOIN users p ON p.id = e.payerId
        INNER JOIN expense_shares s ON s.expenseId = e.id
        INNER JOIN users r ON r.id = s.userId
        WHERE e.isSettlement = 1 AND e.awaitingUserId IS NOT NULL
        ORDER BY e.createdAt DESC, e.id DESC
        """
    )
    fun observePendingSettlements(): Flow<List<PendingSettlementRow>>

    /** What [payerId] recorded as paid to [receiverId] in a group and is still waiting for confirmation. */
    @Query(
        """
        SELECT COALESCE(SUM(e.amount), 0) FROM expenses e
        INNER JOIN expense_shares s ON s.expenseId = e.id
        WHERE e.groupId = :groupId AND e.isSettlement = 1 AND e.awaitingUserId IS NOT NULL
          AND e.payerId = :payerId AND s.userId = :receiverId
        """
    )
    suspend fun getPendingSettlementSum(groupId: Long, payerId: Long, receiverId: Long): Long

    /** The repayment was confirmed: from now on it counts. */
    @Query("UPDATE expenses SET awaitingUserId = NULL WHERE id = :expenseId")
    suspend fun markConfirmed(expenseId: Long)

    @Query(
        """
        SELECT e.id AS id, e.description AS description, e.category AS category,
            e.amount AS amount, e.date AS date, e.payerId AS payerId,
            u.name AS payerName, u.isMe AS payerIsMe,
            COALESCE((SELECT s.amount FROM expense_shares s
                WHERE s.expenseId = e.id AND s.userId = :meId), 0) AS myShare,
            (SELECT COUNT(*) FROM expense_shares s WHERE s.expenseId = e.id) AS participantCount,
            e.isSettlement AS isSettlement,
            (SELECT COUNT(*) FROM expense_items i WHERE i.expenseId = e.id) AS itemCount,
            (SELECT GROUP_CONCAT(s.userId) FROM expense_shares s WHERE s.expenseId = e.id) AS shareUserIds,
            e.awaitingUserId AS awaitingUserId,
            (SELECT w.name FROM users w WHERE w.id = e.awaitingUserId) AS awaitingName,
            COALESCE((SELECT w.isMe FROM users w WHERE w.id = e.awaitingUserId), 0) AS awaitingIsMe
        FROM expenses e
        INNER JOIN users u ON u.id = e.payerId
        WHERE e.groupId = :groupId
        ORDER BY e.date DESC, e.id DESC
        """
    )
    fun observeGroupExpenses(groupId: Long, meId: Long): Flow<List<ExpenseListRow>>

    @Query(
        """
        SELECT e.category AS category, SUM(s.amount) AS total
        FROM expense_shares s
        INNER JOIN expenses e ON e.id = s.expenseId
        WHERE s.userId = :meId AND e.isSettlement = 0
          AND e.date BETWEEN :fromDay AND :toDay
          AND (:groupId < 0 OR e.groupId = :groupId)
        GROUP BY e.category
        ORDER BY total DESC
        """
    )
    fun observeMyCategoryTotals(meId: Long, fromDay: Long, toDay: Long, groupId: Long): Flow<List<CategoryTotal>>

    // ---- for the spending summary (docs/ai.md); all of them: my part, spending only, days in [fromDay, toDay] ----

    @Query(
        """
        SELECT e.category AS category, SUM(s.amount) AS total
        FROM expense_shares s
        INNER JOIN expenses e ON e.id = s.expenseId
        WHERE s.userId = :meId AND e.isSettlement = 0 AND e.date BETWEEN :fromDay AND :toDay
        GROUP BY e.category
        ORDER BY total DESC
        """
    )
    suspend fun getMyCategoryTotals(meId: Long, fromDay: Long, toDay: Long): List<CategoryTotal>

    /** How many expenses I have a part in. */
    @Query(
        """
        SELECT COUNT(*) FROM expense_shares s
        INNER JOIN expenses e ON e.id = s.expenseId
        WHERE s.userId = :meId AND e.isSettlement = 0 AND e.date BETWEEN :fromDay AND :toDay
        """
    )
    suspend fun getMyExpenseCount(meId: Long, fromDay: Long, toDay: Long): Int

    /** Receipt items by product category (from the item-name model; null = not known). */
    @Query(
        """
        SELECT i.category AS category, SUM(x.amount) AS total
        FROM expense_item_shares x
        INNER JOIN expense_items i ON i.id = x.itemId
        INNER JOIN expenses e ON e.id = i.expenseId
        WHERE x.userId = :meId AND e.isSettlement = 0 AND e.date BETWEEN :fromDay AND :toDay
        GROUP BY i.category
        ORDER BY total DESC
        """
    )
    suspend fun getMyItemCategoryTotals(meId: Long, fromDay: Long, toDay: Long): List<CategoryTotal>

    /** Receipt items by name, what I spent most on first. */
    @Query(
        """
        SELECT i.name AS name, i.category AS category, SUM(x.amount) AS total, COUNT(*) AS count
        FROM expense_item_shares x
        INNER JOIN expense_items i ON i.id = x.itemId
        INNER JOIN expenses e ON e.id = i.expenseId
        WHERE x.userId = :meId AND e.isSettlement = 0 AND e.date BETWEEN :fromDay AND :toDay
        GROUP BY i.name, i.category
        ORDER BY total DESC
        LIMIT :limit
        """
    )
    suspend fun getMyItemTotals(meId: Long, fromDay: Long, toDay: Long, limit: Int): List<ItemTotal>

    /** Every group's spending and my share of it. */
    @Query(
        """
        SELECT g.name AS groupName, SUM(e.amount) AS total, COUNT(*) AS count,
            COALESCE(SUM((SELECT s.amount FROM expense_shares s WHERE s.expenseId = e.id AND s.userId = :meId)), 0) AS mine
        FROM expenses e
        INNER JOIN friend_groups g ON g.id = e.groupId
        WHERE e.isSettlement = 0 AND e.date BETWEEN :fromDay AND :toDay
        GROUP BY g.id
        ORDER BY total DESC
        """
    )
    suspend fun getGroupTotals(meId: Long, fromDay: Long, toDay: Long): List<GroupTotal>

    @Query(
        """
        SELECT e.category AS category, SUM(e.amount) AS total
        FROM expenses e
        WHERE e.isSettlement = 0
          AND e.date BETWEEN :fromDay AND :toDay
          AND (:groupId < 0 OR e.groupId = :groupId)
        GROUP BY e.category
        ORDER BY total DESC
        """
    )
    fun observeAllCategoryTotals(fromDay: Long, toDay: Long, groupId: Long): Flow<List<CategoryTotal>>

    @Query(
        """
        SELECT e.date AS date, SUM(s.amount) AS total
        FROM expense_shares s
        INNER JOIN expenses e ON e.id = s.expenseId
        WHERE s.userId = :meId AND e.isSettlement = 0
          AND e.date BETWEEN :fromDay AND :toDay
          AND (:groupId < 0 OR e.groupId = :groupId)
        GROUP BY e.date
        """
    )
    fun observeMyShareByDay(meId: Long, fromDay: Long, toDay: Long, groupId: Long): Flow<List<DayTotal>>

    @Query(
        """
        SELECT e.date AS date, SUM(e.amount) AS total
        FROM expenses e
        WHERE e.isSettlement = 0
          AND e.date BETWEEN :fromDay AND :toDay
          AND (:groupId < 0 OR e.groupId = :groupId)
        GROUP BY e.date
        """
    )
    fun observeAllSpendingByDay(fromDay: Long, toDay: Long, groupId: Long): Flow<List<DayTotal>>

    @Query(
        """
        SELECT e.date AS date, g.name AS groupName, e.description AS description,
            e.category AS category, u.name AS payerName, e.amount AS amount,
            e.isSettlement AS isSettlement,
            (SELECT GROUP_CONCAT(su.name || ':' || s.amount, '|')
                FROM expense_shares s
                INNER JOIN users su ON su.id = s.userId
                WHERE s.expenseId = e.id) AS shares
        FROM expenses e
        INNER JOIN friend_groups g ON g.id = e.groupId
        INNER JOIN users u ON u.id = e.payerId
        ORDER BY e.date, e.id
        """
    )
    suspend fun exportRows(): List<ExpenseExportRow>
}

@Dao
interface ItemNameDao {
    @Query("SELECT * FROM item_names WHERE store = :store AND raw = :raw")
    suspend fun get(store: String, raw: String): ItemNameEntity?

    /** The same receipt line from any store, the user's own names and the newest first. */
    @Query("SELECT * FROM item_names WHERE raw = :raw ORDER BY fromUser DESC, updatedAt DESC LIMIT 1")
    suspend fun getFromAnyStore(raw: String): ItemNameEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: ItemNameEntity)
}

@Dao
interface InsightDao {
    @Insert
    suspend fun insert(insight: InsightEntity): Long

    @Query("SELECT * FROM insights ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<InsightEntity>>

    /** When the last weekly (not "Podsumuj teraz") summary was written; null before the first one. */
    @Query("SELECT MAX(createdAt) FROM insights WHERE manual = 0")
    suspend fun lastAutomaticAt(): Long?

    @Query("SELECT COUNT(*) FROM insights WHERE manual = 1 AND createdAt > :since")
    suspend fun countManualSince(since: Long): Int
}

@Dao
interface ActivityLogDao {
    @Insert
    suspend fun insert(log: ActivityLogEntity): Long

    @Query("SELECT * FROM activity_logs ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<ActivityLogEntity>>

    @Query(
        """
        SELECT a.id AS id, a.groupId AS groupId, g.name AS groupName,
            a.actionType AS actionType, a.description AS description,
            a.seen AS seen, a.involvesMe AS involvesMe, a.timestamp AS timestamp
        FROM activity_logs a
        LEFT JOIN friend_groups g ON g.id = a.groupId
        WHERE a.hidden = 0
        ORDER BY a.timestamp DESC, a.id DESC
        """
    )
    fun observeItems(): Flow<List<ActivityItem>>

    @Query("SELECT COUNT(*) FROM activity_logs WHERE seen = 0 AND hidden = 0")
    fun observeUnreadCount(): Flow<Int>

    /** Deletes an entry from the list on this phone (it stays on the server and on the others' phones). */
    @Query("UPDATE activity_logs SET hidden = 1, seen = 1 WHERE id IN (:ids)")
    suspend fun hide(ids: List<Long>)

    /** Brings deleted entries back to the list ("Cofnij" right after deleting them). */
    @Query("UPDATE activity_logs SET hidden = 0 WHERE id IN (:ids)")
    suspend fun unhide(ids: List<Long>)

    @Query("UPDATE activity_logs SET hidden = 0 WHERE hidden = 1")
    suspend fun unhideAll()

    @Query("SELECT COUNT(*) FROM activity_logs WHERE hidden = 1")
    fun observeHiddenCount(): Flow<Int>

    @Query("UPDATE activity_logs SET seen = 1")
    suspend fun markAllSeen()

    @Query("UPDATE activity_logs SET seen = 1 WHERE id = :id")
    suspend fun markSeen(id: Long)

    @Query("DELETE FROM activity_logs")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM activity_logs WHERE uid = :uid")
    suspend fun countByUid(uid: String): Int
}

/** The offline queue: changes waiting to be sent to the server. */
@Dao
interface PendingOpDao {
    @Insert
    suspend fun insert(op: PendingOpEntity): Long

    @Query("SELECT * FROM pending_ops ORDER BY id LIMIT :limit")
    suspend fun first(limit: Int): List<PendingOpEntity>

    @Query("DELETE FROM pending_ops WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)

    @Query("SELECT COUNT(*) FROM pending_ops")
    suspend fun count(): Int

    @Query("SELECT COUNT(*) FROM pending_ops")
    fun observeCount(): Flow<Int>
}