package com.fairshare.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

/*
 * SQLite tables (file: fairshare.db in the app's private databases folder).
 *
 * All money amounts are stored as Long in grosze (1 zł = 100), never as Double,
 * so splitting and summing never loses a grosz to rounding.
 *
 * The database is a copy of what the user's groups hold on the server (docs/chmura.md). Local ids (Long) stay
 * on this phone and are what the UI uses; `uid` is the id shared with the server and the other phones.
 */

/**
 * A person. Exactly one row has isMe = true: the logged-in account. [hasAccount] is false for someone added
 * by name who does not use the app (yet); such a person can be taken over when they join the group.
 */
@Entity(
    tableName = "users",
    indices = [Index("name"), Index("uid", unique = true)],
)
data class UserEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: String = UUID.randomUUID().toString(),
    val name: String,
    val isMe: Boolean = false,
    /**
     * The profile photo on this phone: a file path with "?v=<photo id>". For me the photo I chose; for the others
     * the one downloaded from the server ([remotePhotoId]).
     */
    val photoUri: String? = null,
    val paymentDetails: String? = null,
    val defaultCurrency: String = "PLN",
    val hasAccount: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    /**
     * Id of this person's profile photo on the server, null = none. When [photoUri] does not end with it, the
     * photo is downloaded at the next sync.
     */
    val remotePhotoId: String? = null,
)

/** A group of friends sharing costs (a trip, a flat, ...). */
@Entity(tableName = "friend_groups", indices = [Index("uid", unique = true)])
data class GroupEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: String = UUID.randomUUID().toString(),
    val name: String,
    val archived: Boolean = false,
    /** Code others join with, e.g. "K7MQ-2XPA" (stored without the dash). The server may replace it. */
    val inviteCode: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

/** Which user belongs to which group (many-to-many). */
@Entity(
    tableName = "group_members",
    primaryKeys = ["groupId", "userId"],
    foreignKeys = [
        ForeignKey(
            entity = GroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = UserEntity::class,
            parentColumns = ["id"],
            childColumns = ["userId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("userId")],
)
data class GroupMemberEntity(
    val groupId: Long,
    val userId: Long,
    val joinedAt: Long = System.currentTimeMillis(),
)

/** One expense paid by [payerId] inside a group. */
@Entity(
    tableName = "expenses",
    foreignKeys = [
        ForeignKey(
            entity = GroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = UserEntity::class,
            parentColumns = ["id"],
            childColumns = ["payerId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("groupId"), Index("payerId"), Index("date"), Index("uid", unique = true)],
)
data class ExpenseEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: String = UUID.randomUUID().toString(),
    val groupId: Long,
    val payerId: Long,
    /** Total in grosze. */
    val amount: Long,
    val description: String,
    /** [com.fairshare.data.model.ExpenseCategory] name, null = not chosen. */
    val category: String?,
    /** Day of the expense as LocalDate.toEpochDay(). */
    val date: Long,
    /** True for a recorded repayment. Settlements change balances and stay out of spending stats. */
    val isSettlement: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    /**
     * A repayment that waits until this person (the other side) confirms it: until then it does not count in any
     * balance. null = counts (confirmed, recorded with someone without an account, or not a repayment).
     */
    val awaitingUserId: Long? = null,
)

/** How much of an expense one participant owes. Shares of one expense always sum to its amount. */
@Entity(
    tableName = "expense_shares",
    primaryKeys = ["expenseId", "userId"],
    foreignKeys = [
        ForeignKey(
            entity = ExpenseEntity::class,
            parentColumns = ["id"],
            childColumns = ["expenseId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = UserEntity::class,
            parentColumns = ["id"],
            childColumns = ["userId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("userId")],
)
data class ExpenseShareEntity(
    val expenseId: Long,
    val userId: Long,
    /** Share in grosze. */
    val amount: Long,
)

/**
 * One line of the receipt of an expense split by items ("kto co brał"). An expense split equally or by typed amounts
 * has no rows here. The prices of an expense's items always sum to its amount.
 */
@Entity(
    tableName = "expense_items",
    foreignKeys = [
        ForeignKey(
            entity = ExpenseEntity::class,
            parentColumns = ["id"],
            childColumns = ["expenseId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("expenseId")],
)
data class ExpenseItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val expenseId: Long,
    val name: String,
    /** Price in grosze, after discounts. Negative for a discount line. */
    val price: Long,
    /** Order on the receipt, from 0. */
    val position: Int,
    /** Product category from the item-name model ([com.fairshare.data.model.ItemCategory] key), null when typed by hand. */
    val category: String? = null,
)

/**
 * How much of one item one person pays. The rows of one item sum to its price, and all rows of one person in an
 * expense sum to that person's row in expense_shares.
 */
@Entity(
    tableName = "expense_item_shares",
    primaryKeys = ["itemId", "userId"],
    foreignKeys = [
        ForeignKey(
            entity = ExpenseItemEntity::class,
            parentColumns = ["id"],
            childColumns = ["itemId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = UserEntity::class,
            parentColumns = ["id"],
            childColumns = ["userId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("userId")],
)
data class ExpenseItemShareEntity(
    val itemId: Long,
    val userId: Long,
    /** Share of the item in grosze. */
    val amount: Long,
)

/** Activity feed: my own changes and, after a sync, what the others did in my groups. `seen` stays on this phone. */
@Entity(
    tableName = "activity_logs",
    indices = [Index("timestamp"), Index("groupId"), Index("uid", unique = true)],
)
data class ActivityLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: String = UUID.randomUUID().toString(),
    val groupId: Long? = null,
    val actionType: String,
    val description: String,
    val seen: Boolean = false,
    val timestamp: Long = System.currentTimeMillis(),
    /** True when the phone owner paid or has a share in it (used by the "Dotyczy mnie" filter). */
    @ColumnInfo(defaultValue = "1") val involvesMe: Boolean = true,
    /** Deleted from the list by the user. Kept as a row, so a full sync does not bring it back. */
    @ColumnInfo(defaultValue = "0") val hidden: Boolean = false,
)

/**
 * Dictionary of receipt item names (docs/ai.md): how a line printed by a store ("PomKoktajl 0,5kg") is named in the
 * app ("Pomidory koktajlowe 0,5 kg") and which product category it is. Filled by the item-name model and by the
 * user's own corrections, which always win; a line already here is never sent to the model again. Only on this
 * phone, like a keyboard's dictionary.
 */
@Entity(tableName = "item_names", primaryKeys = ["store", "raw"])
data class ItemNameEntity(
    /** Store name normalized by [com.fairshare.data.ai.ItemPolisher.key], "" when the receipt had none. */
    val store: String,
    /** The line as read from the receipt, normalized the same way. */
    val raw: String,
    val name: String,
    val category: String?,
    /** Typed by the user: the model never replaces it. */
    val fromUser: Boolean,
    val updatedAt: Long = System.currentTimeMillis(),
)

/** One spending summary written by the summary model (docs/ai.md). Only on this phone. */
@Entity(tableName = "insights")
data class InsightEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val createdAt: Long = System.currentTimeMillis(),
    /** First and last day it covers, LocalDate.toEpochDay(). */
    val periodStart: Long,
    val periodEnd: Long,
    /** Short headline, also the notification text. */
    val title: String,
    /** JSON written by [com.fairshare.data.ai.InsightWriter]: {"summary": "...", "tips": [{"text", "saving"}]}. */
    val body: String,
    /** Which model wrote it. */
    val model: String,
    /** True for "Podsumuj teraz"; the weekly one is automatic. */
    val manual: Boolean,
)

/**
 * A change made on this phone that the server has not confirmed yet (the offline queue). [type] is one of
 * [com.fairshare.data.sync.Ops], [payload] its JSON. Sent in [id] order; removed once the server answered.
 */
@Entity(tableName = "pending_ops")
data class PendingOpEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String,
    val payload: String,
    val createdAt: Long = System.currentTimeMillis(),
)
