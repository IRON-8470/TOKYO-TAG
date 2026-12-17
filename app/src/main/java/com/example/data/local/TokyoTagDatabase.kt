package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [GpsLogEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class TokyoTagDatabase : RoomDatabase() {
    abstract fun gpsLogDao(): GpsLogDao

    companion object {
        @Volatile
        private var instance: TokyoTagDatabase? = null

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE gps_logs ADD COLUMN logId TEXT NOT NULL DEFAULT ''")
                db.execSQL("UPDATE gps_logs SET logId = 'legacy_' || id WHERE logId = ''")
                db.execSQL("ALTER TABLE gps_logs ADD COLUMN teamId TEXT")
                db.execSQL("ALTER TABLE gps_logs ADD COLUMN roleName TEXT")
                db.execSQL("ALTER TABLE gps_logs ADD COLUMN gpsConsentGranted INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE gps_logs ADD COLUMN altitudeMeters REAL")
                db.execSQL("ALTER TABLE gps_logs ADD COLUMN bearingDegrees REAL")
                db.execSQL("ALTER TABLE gps_logs ADD COLUMN syncedAtMillis INTEGER")
                db.execSQL("ALTER TABLE gps_logs ADD COLUMN syncStatus TEXT NOT NULL DEFAULT 'PENDING'")
                db.execSQL(
                    "UPDATE gps_logs SET syncStatus = CASE WHEN isSynced = 1 THEN 'SYNCED' ELSE 'PENDING' END"
                )
                db.execSQL("ALTER TABLE gps_logs ADD COLUMN isWeakSignal INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_gps_logs_logId ON gps_logs(logId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_gps_logs_syncStatus ON gps_logs(syncStatus)")
            }
        }

        fun getInstance(context: Context): TokyoTagDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    TokyoTagDatabase::class.java,
                    "tokyo_tag_local.db",
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
