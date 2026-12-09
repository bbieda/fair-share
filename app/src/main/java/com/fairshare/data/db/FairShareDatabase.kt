package com.fairshare.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Local copy of the user's data on the server (docs/chmura.md), plus the queue of changes not sent yet.
 * Since version 6 (sync with the server) older databases are dropped: the data lives on the server now and
 * the old local-only ids cannot be matched with it.
 */
@Database(
    entities = [
        UserEntity::class,
        GroupEntity::class,
        GroupMemberEntity::class,
        ExpenseEntity::class,
        ExpenseShareEntity::class,
        ActivityLogEntity::class,
        ExpenseItemEntity::class,
        ExpenseItemShareEntity::class,
        PendingOpEntity::class,
        ItemNameEntity::class,
        InsightEntity::class,
    ],
    version = 8,
    exportSchema = true,
)
abstract class FairShareDatabase : RoomDatabase() {
    abstract fun userDao(): UserDao
    abstract fun groupDao(): GroupDao
    abstract fun expenseDao(): ExpenseDao
    abstract fun activityLogDao(): ActivityLogDao
    abstract fun pendingOpDao(): PendingOpDao
    abstract fun itemNameDao(): ItemNameDao
    abstract fun insightDao(): InsightDao

    companion object {
        /** File name of the SQLite database: /data/data/com.fairshare/databases/fairshare.db */
        const val FILE_NAME = "fairshare.db"

        /**
         * [onWiped]: the local copy was dropped and must be downloaded again in full (see below).
         */
        fun build(context: Context, onWiped: () -> Unit = {}): FairShareDatabase =
            Room.databaseBuilder(context.applicationContext, FairShareDatabase::class.java, FILE_NAME)
                // Up to version 5 the data was local only; it is not carried over to the server
                .fallbackToDestructiveMigrationFrom(1, 2, 3, 4, 5)
                .addMigrations(MIGRATION_6_7, MIGRATION_7_8)
                // A newer version of the app ran on this phone before (e.g. a build from another branch): instead
                // of refusing to start, the local copy is dropped and downloaded again, since the data lives on the
                // server. Only changes not sent yet and this phone's own extras (item names dictionary, summaries)
                // are lost.
                .fallbackToDestructiveMigrationOnDowngrade()
                .addCallback(object : Callback() {
                    override fun onDestructiveMigration(db: SupportSQLiteDatabase) = onWiped()
                })
                .build()

        /** 7: product category of receipt items, the dictionary of item names and the spending summaries (docs/ai.md). */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `expense_items` ADD COLUMN `category` TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `item_names` (`store` TEXT NOT NULL, `raw` TEXT NOT NULL, " +
                        "`name` TEXT NOT NULL, `category` TEXT, `fromUser` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`store`, `raw`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `insights` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, `periodStart` INTEGER NOT NULL, `periodEnd` INTEGER NOT NULL, " +
                        "`title` TEXT NOT NULL, `body` TEXT NOT NULL, `model` TEXT NOT NULL, `manual` INTEGER NOT NULL)"
                )
            }
        }

        /**
         * 8: repayments confirmed by the other side, profile photos from the server, activity entries the user
         * deleted (docs/chmura.md).
         */
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `expenses` ADD COLUMN `awaitingUserId` INTEGER")
                db.execSQL("ALTER TABLE `users` ADD COLUMN `remotePhotoId` TEXT")
                db.execSQL("ALTER TABLE `activity_logs` ADD COLUMN `hidden` INTEGER NOT NULL DEFAULT 0")
            }
        }
    }
}
