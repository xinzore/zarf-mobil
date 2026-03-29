package com.zarf.mail.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.zarf.mail.data.local.dao.AccountDao
import com.zarf.mail.data.local.dao.EmailDao
import com.zarf.mail.data.local.entity.AccountEntity
import com.zarf.mail.data.local.entity.EmailEntity
import com.zarf.mail.data.local.entity.SyncStateEntity

@Database(
    entities = [
        EmailEntity::class,
        AccountEntity::class,
        SyncStateEntity::class
    ],
    version = 8,
    exportSchema = false
)
abstract class ZarfDatabase : RoomDatabase() {
    abstract fun emailDao(): EmailDao
    abstract fun accountDao(): AccountDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE emails ADD COLUMN messageId TEXT")
                db.execSQL("ALTER TABLE emails ADD COLUMN inReplyTo TEXT")
                db.execSQL("ALTER TABLE emails ADD COLUMN referencesHeader TEXT")
                db.execSQL("ALTER TABLE emails ADD COLUMN threadId TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_emails_accountEmail_threadId ON emails(accountEmail, threadId)")
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // API providers use non-UID identifiers; keeping this unique caused row replacement.
                db.execSQL("DROP INDEX IF EXISTS index_emails_accountEmail_uid_folder")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_emails_accountEmail_uid_folder ON emails(accountEmail, uid, folder)"
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sync_states ADD COLUMN syncToken TEXT")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sync_states ADD COLUMN uidValidity INTEGER")
                db.execSQL("ALTER TABLE sync_states ADD COLUMN highestModSeq INTEGER")
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sync_states ADD COLUMN visibleLimit INTEGER NOT NULL DEFAULT 100")
                db.execSQL("ALTER TABLE sync_states ADD COLUMN hasMoreMessages INTEGER NOT NULL DEFAULT 0")
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE accounts ADD COLUMN imapUsername TEXT")
                db.execSQL("ALTER TABLE accounts ADD COLUMN smtpUsername TEXT")
            }
        }
    }
}
