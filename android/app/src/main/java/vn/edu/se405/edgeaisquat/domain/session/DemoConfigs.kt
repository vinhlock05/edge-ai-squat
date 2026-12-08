package vn.edu.se405.edgeaisquat.domain.session

import vn.edu.se405.edgeaisquat.domain.assessment.CycleAssessor
import vn.edu.se405.edgeaisquat.domain.assessment.SquatTemplate
import vn.edu.se405.edgeaisquat.domain.baseline.BaselineConfig
import vn.edu.se405.edgeaisquat.domain.feature.FeatureExtractor
import vn.edu.se405.edgeaisquat.domain.feature.FeatureQualityConfig
import vn.edu.se405.edgeaisquat.domain.feature.StandingCalibration
import vn.edu.se405.edgeaisquat.domain.proposed.P1Config
import vn.edu.se405.edgeaisquat.domain.proposed.P1MotionAnalyzer

enum class AnalysisMethod { B0, P1 }

/**
 * The single source of demo configuration, shared by the live app and offline replay so
 * both run identical settings. Status NOT_LOCKED: chosen for the demo by hand, not on
 * development data; they must be re-selected on development data and locked before test.
 */
object DemoConfigs {
    const val STATUS = "NOT_LOCKED"

    val quality = FeatureQualityConfig(minVisibility = .5f, minPresence = null, minVectorLengthPx = 1.0)
    val missingData = MissingDataConfig(maxTolerableGapMs = 400)
    const val CALIBRATION_SAMPLES = 6

    /**
     * DV14: the leg is chosen per session during calibration (mean hip/knee/ankle visibility
     * over the first [CALIBRATION_SAMPLES] pose frames). Below this difference LEFT is kept.
     * Set by hand after the T1 error analysis, not tuned on any split: post-hoc, NOT_LOCKED.
     */
    const val SIDE_MIN_VISIBILITY_DIFFERENCE = 0.10

    /**
     * v2: on pilot poses the projected standing knee angle peaks around 150–165°, and the
     * clips have no long still-standing period, so v1 (160°, 12 samples) rarely calibrated.
     * L_ref sums thigh + shank lengths, so it does not depend on this angle threshold.
     */
    val b0 = BaselineConfig("demo-b0-v2", .35, 150.0, 135.0, 10.0, 18.0, 700)

    /** Same phase thresholds as B0; P1 adds Δt-EMA, quality window, dwell and velocity gate. */
    val p1 = P1Config(
        configId = "demo-p1-v2",
        emaTauMs = 120.0,
        fixedEmaAlpha = b0.emaAlpha,
        standingEnterDeg = b0.standingEnterDeg,
        standingExitDeg = b0.standingExitDeg,
        reversalEnterDeg = b0.reversalEnterDeg,
        reversalExitDeg = b0.reversalExitDeg,
        phaseDwellMs = 100,
        qualityWindowMs = 500,
        requiredValidTimeRatio = .7,
        maxObservationContributionMs = 100,
        maxAngleVelocityDegPerSecond = 900.0,
        maxGapMs = b0.maxGapMs,
    )

    /** One component at a time on top of "all off" (which follows B0's phase rules). */
    val p1Ablations: Map<String, P1Config> = run {
        val off = p1.copy(configId = "demo-p1-off", emaTauMs = null, phaseDwellMs = 0, qualityWindowMs = 0,
            maxAngleVelocityDegPerSecond = null)
        linkedMapOf(
            "P1_off" to off,
            "P1_ema" to off.copy(configId = "demo-p1-ema", emaTauMs = p1.emaTauMs),
            "P1_quality" to off.copy(configId = "demo-p1-quality", qualityWindowMs = p1.qualityWindowMs),
            "P1_dwell" to off.copy(configId = "demo-p1-dwell", phaseDwellMs = p1.phaseDwellMs),
            "P1_gate" to off.copy(configId = "demo-p1-gate", maxAngleVelocityDegPerSecond = p1.maxAngleVelocityDegPerSecond),
            "P1_full" to p1,
        )
    }

    fun calibration() = StandingCalibration.autoSide(FeatureExtractor(quality), CALIBRATION_SAMPLES, b0.standingEnterDeg,
        SIDE_MIN_VISIBILITY_DIFFERENCE)

    /**
     * [template] enables C1/C2 with the same rule for both methods; null = not assessed. The
     * analyzers read the leg of the calibrated reference; a template from the other leg is not scored.
     */
    fun analyzerFactory(
        method: AnalysisMethod,
        p1Config: P1Config = p1,
        template: SquatTemplate? = null,
    ): (StandingReferenceProvider) -> LiveMotionAnalyzer {
        val assessor = template?.let(::CycleAssessor)
        return when (method) {
            AnalysisMethod.B0 -> { refs -> BaselineMotionAnalyzer(b0, quality, refs, missingData, assessor) }
            AnalysisMethod.P1 -> { refs -> P1MotionAnalyzer(p1Config, quality, refs, missingData, assessor) }
        }
    }

    fun coordinator(
        session: SessionController,
        method: AnalysisMethod,
        sink: LiveOutputSink = LiveOutputSink { _, _ -> },
        template: SquatTemplate? = null,
    ) = LiveWorkoutCoordinator(session, calibration(), analyzerFactory(method, template = template), sink)
}
