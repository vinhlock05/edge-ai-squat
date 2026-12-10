package vn.edu.se405.edgeaisquat.history.room

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase

/** C04: local history database. Version 1 = the seven tables of the stage-2 design. */
@Database(
    entities = [
        ExerciseDefinitionEntity::class, TemplateVersionEntity::class, WorkoutSessionEntity::class,
        AnalysisSegmentEntity::class, RepetitionResultEntity::class, CriterionAssessmentEntity::class,
        FeedbackEventEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class SquatDatabase : RoomDatabase() {
    abstract fun historyDao(): HistoryDao

    companion object {
        const val NAME = "squat-history.db"

        /** Template versions are immutable: any UPDATE is rejected by the database itself. */
        const val IMMUTABLE_TEMPLATE_TRIGGER =
            "CREATE TRIGGER IF NOT EXISTS template_version_immutable BEFORE UPDATE ON template_version " +
                "BEGIN SELECT RAISE(ABORT, 'template_version is immutable'); END"

        private val callback = object : Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                db.execSQL(IMMUTABLE_TEMPLATE_TRIGGER)
            }
        }

        @Volatile private var instance: SquatDatabase? = null

        /** App-wide instance; the database file is opened on first query, not here. */
        fun get(context: Context): SquatDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, SquatDatabase::class.java, NAME)
                .addCallback(callback)
                .build()
                .also { instance = it }
        }

        /** In-memory database for tests. */
        fun inMemory(context: Context): SquatDatabase =
            Room.inMemoryDatabaseBuilder(context, SquatDatabase::class.java)
                .allowMainThreadQueries()
                .addCallback(callback)
                .build()
    }
}
