package vn.edu.se405.edgeaisquat.history

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import vn.edu.se405.edgeaisquat.domain.assessment.SquatTemplate
import vn.edu.se405.edgeaisquat.domain.assessment.TemplateBuilder
import vn.edu.se405.edgeaisquat.domain.assessment.TemplateStatus
import vn.edu.se405.edgeaisquat.domain.feature.ObservedSide

/**
 * Keeps the one active C1/C2 template in a small tab-separated file: derived numbers only
 * (angle target, duration ranges), no images or keypoints. Writes are atomic like history.
 */
class TemplateStore(private val file: File) {
    fun save(template: SquatTemplate) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(encode(template), Charsets.UTF_8)
        try {
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** Null when there is no template or the file is unreadable (then C1/C2 stay UNKNOWN). */
    fun load(): SquatTemplate? =
        if (!file.exists()) null else runCatching { decode(file.readText(Charsets.UTF_8)) }.getOrNull()

    fun clear() {
        file.delete()
    }

    companion object {
        private const val VERSION = "squat-template-v1"

        fun encode(t: SquatTemplate): String = listOf(VERSION, t.templateId, t.status, t.side, t.maxBottomKneeDeg,
            t.descentMs.first, t.descentMs.last, t.ascentMs.first, t.ascentMs.last, t.referenceRepetitions,
            t.source.replace('\t', ' ').replace('\n', ' ')).joinToString("\t") + "\n"

        fun decode(text: String): SquatTemplate {
            val f = text.trim().split('\t')
            require(f.size == 11 && f[0] == VERSION) { "unknown template format" }
            return SquatTemplate(f[1], TemplateStatus.valueOf(f[2]), ObservedSide.valueOf(f[3]), f[4].toDouble(),
                f[5].toLong()..f[6].toLong(), f[7].toLong()..f[8].toLong(), f[9].toInt(), f[10])
        }

        /**
         * PERSONAL template from a saved session's completed repetitions, on the leg that
         * session read (sessions saved before DV14 read LEFT). Null when the session has fewer
         * than [TemplateBuilder.MIN_REFERENCE_REPS] measured repetitions.
         */
        fun fromSession(record: SessionRecord): SquatTemplate? {
            val reps = record.referenceMeasurements
            if (reps.size < TemplateBuilder.MIN_REFERENCE_REPS) return null
            val side = record.side?.side ?: ObservedSide.LEFT
            return TemplateBuilder.fromReference("tpl-${record.sessionId.take(70)}", side, reps,
                "session:${record.sessionId}:${record.methodId}")
        }
    }
}
