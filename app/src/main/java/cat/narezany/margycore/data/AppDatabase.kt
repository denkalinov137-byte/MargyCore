package cat.narezany.margycore.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        SessionEntity::class,
        MessageEntity::class,
        ProviderEntity::class,
        ModelEntity::class,
    ],
    version = 2,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun sessions(): SessionDao
    abstract fun messages(): MessageDao
    abstract fun providers(): ProviderDao
    abstract fun models(): ModelDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        /**
         * Сообщения хода должны иметь номер, чтобы работать откатом.
         * Старые строки остаются без номера — откат к ним просто не предлагается.
         */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN turnId INTEGER")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_messages_turnId ON messages (turnId)")
            }
        }

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "margycore.db",
            ).addMigrations(MIGRATION_1_2).build().also { instance = it }
        }
    }
}
