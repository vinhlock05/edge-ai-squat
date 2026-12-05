package vn.edu.se405.edgeaisquat.history.room

import android.content.Context
import java.io.File
import vn.edu.se405.edgeaisquat.domain.assessment.SquatTemplate
import vn.edu.se405.edgeaisquat.history.SessionHistoryStore
import vn.edu.se405.edgeaisquat.history.SessionRecord
import vn.edu.se405.edgeaisquat.history.TemplateStore

/** Which stored template version is active. Not part of any table: changing it never edits rows. */
interface ActiveTemplatePointer {
    fun get(): String?
    fun set(templateVersionId: String?)
}

class PrefsActiveTemplatePointer(context: Context) : ActiveTemplatePointer {
    private val prefs = context.getSharedPreferences("c1c2", Context.MODE_PRIVATE)
    override fun get(): String? = prefs.getString(KEY, null)
    override fun set(templateVersionId: String?) {
        val editor = prefs.edit()
        if (templateVersionId == null) editor.remove(KEY) else editor.putString(KEY, templateVersionId)
        check(editor.commit()) { "could not store the active template" }
    }

    private companion object {
        const val KEY = "activeTemplateVersionId"
    }
}

/**
 * C04: session history and C1/C2 templates in Room. Blocking; call off the main thread.
 * A template is stored as an immutable version; choosing or clearing the active template
 * only moves [active], so sessions keep pointing to the version they were assessed with.
 */
class HistoryRepository(
    private val db: SquatDatabase,
    private val active: ActiveTemplatePointer,
    private val nowEpochMs: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.historyDao()
    private val idPattern = Regex("[A-Za-z0-9_-]{1,80}")

    fun saveSession(record: SessionRecord) {
        require(record.sessionId.matches(idPattern)) { "unsafe session id" }
        db.runInTransaction {
            dao.insertExercise(SessionMapping.squat)
            dao.replaceSession(SessionMapping.toRows(record))
        }
    }

    /** Newest first, each with the template version it was assessed with. */
    fun listSessions(limit: Int = 100): List<SessionRecord> {
        val sessions = dao.sessions(limit)
        if (sessions.isEmpty()) return emptyList()
        val ids = sessions.map { it.sessionId }
        val segments = dao.segments(ids).groupBy { it.sessionId }
        val reps = dao.repetitions(ids).groupBy { it.sessionId }
        val assessments = dao.assessments(ids).groupBy { it.sessionId }
        val feedback = dao.feedback(ids).groupBy { it.sessionId }
        val templateIds = sessions.mapNotNull { it.templateVersionId }.distinct()
        val templates = if (templateIds.isEmpty()) emptyMap() else dao.templates(templateIds)
            .associate { it.templateVersionId to runCatching { TemplateJson.decode(it.templateJson) }.getOrNull() }
        return sessions.map { s ->
            val id = s.sessionId
            SessionMapping.fromRows(
                SessionRows(s, segments[id].orEmpty(), reps[id].orEmpty(), assessments[id].orEmpty(), feedback[id].orEmpty()),
                s.templateVersionId?.let(templates::get),
            )
        }
    }

    fun deleteSession(sessionId: String) {
        dao.deleteSession(sessionId)
    }

    /** Stores a template version once. The same id with different content is an error. */
    fun saveTemplate(template: SquatTemplate) {
        val row = SessionMapping.templateRow(template, nowEpochMs())
        db.runInTransaction {
            dao.insertExercise(SessionMapping.squat)
            val existing = dao.template(row.templateVersionId)
            if (existing == null) {
                dao.insertTemplate(row)
            } else {
                check(existing.contentHash == row.contentHash) { "template ${row.templateVersionId} already stored with other content" }
            }
        }
    }

    /** Null when none is active or it cannot be read (then C1/C2 stay UNKNOWN). */
    fun activeTemplate(): SquatTemplate? {
        val id = active.get() ?: return null
        return dao.template(id)?.let { runCatching { TemplateJson.decode(it.templateJson) }.getOrNull() }
    }

    fun setActiveTemplate(template: SquatTemplate?) {
        if (template != null) saveTemplate(template)
        active.set(template?.templateId)
    }

    /**
     * One-time import of the file history used before Room. The files are left in place;
     * [marker] records that the import ran so it is not repeated.
     */
    fun importLegacyOnce(historyDir: File, templateFile: File, marker: File): Int {
        if (marker.exists()) return 0
        val legacyTemplate = TemplateStore(templateFile).load()
        if (legacyTemplate != null) {
            saveTemplate(legacyTemplate)
            if (active.get() == null) active.set(legacyTemplate.templateId)
        }
        var imported = 0
        for (record in SessionHistoryStore(historyDir).list()) {
            val templateId = record.c1c2Status.removePrefix(SessionRecord.personalTemplate(""))
                .takeIf { record.c1c2Status.startsWith(SessionRecord.personalTemplate("")) && dao.template(it) != null }
            saveSession(record.copy(templateVersionId = templateId))
            imported++
        }
        marker.parentFile?.mkdirs()
        marker.writeText("imported $imported sessions\n")
        return imported
    }

    companion object {
        fun open(context: Context) = HistoryRepository(SquatDatabase.get(context), PrefsActiveTemplatePointer(context.applicationContext))
    }
}
