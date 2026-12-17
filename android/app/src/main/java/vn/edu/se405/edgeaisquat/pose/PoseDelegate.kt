package vn.edu.se405.edgeaisquat.pose

import com.google.mediapipe.tasks.core.Delegate

/**
 * Where MediaPipe runs the pose model. CPU is the measured default; GPU exists for the
 * processing-time comparison (docs/31, part G). Analysis is the same on both.
 */
enum class PoseDelegate(val label: String, val mediaPipe: Delegate) {
    CPU("CPU", Delegate.CPU),
    GPU("GPU", Delegate.GPU);

    companion object {
        val DEFAULT = CPU
    }
}
