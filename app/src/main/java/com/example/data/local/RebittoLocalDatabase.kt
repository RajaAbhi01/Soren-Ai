package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        ChatSessionEntity::class,
        ChatMessageEntity::class,
        LocalFileEntity::class,
        UserMemoryEntity::class,
        LocalModelEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class RebittoLocalDatabase : RoomDatabase() {
    abstract fun localVaultDao(): LocalVaultDao
    abstract fun localModelDao(): LocalModelDao

    companion object {
        private const val DATABASE_NAME = "rebitto_encrypted_vault.db"

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE chat_sessions ADD COLUMN isPinned INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `user_memories` (
                        `id` TEXT NOT NULL,
                        `ownerUid` TEXT NOT NULL,
                        `encryptedCategory` TEXT NOT NULL,
                        `encryptedFact` TEXT NOT NULL,
                        `createdAtMillis` INTEGER NOT NULL,
                        `updatedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`id`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_user_memories_ownerUid_updatedAtMillis` ON `user_memories` (`ownerUid`, `updatedAtMillis`)"
                )
            }
        }

        @Volatile
        private var INSTANCE: RebittoLocalDatabase? = null

        fun getInstance(context: Context): RebittoLocalDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    RebittoLocalDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(MIGRATION_2_3)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
