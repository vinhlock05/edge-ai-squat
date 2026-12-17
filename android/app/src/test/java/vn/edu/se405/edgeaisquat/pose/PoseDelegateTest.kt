package vn.edu.se405.edgeaisquat.pose

import com.google.mediapipe.tasks.core.Delegate
import org.junit.Assert.assertEquals
import org.junit.Test

class PoseDelegateTest {
    @Test
    fun `each choice maps to the MediaPipe delegate of the same name`() {
        assertEquals(Delegate.CPU, PoseDelegate.CPU.mediaPipe)
        assertEquals(Delegate.GPU, PoseDelegate.GPU.mediaPipe)
    }

    @Test
    fun `CPU stays the default so earlier measurements keep their meaning`() {
        assertEquals(PoseDelegate.CPU, PoseDelegate.DEFAULT)
        assertEquals(listOf("CPU", "GPU"), PoseDelegate.entries.map { it.label })
    }
}
