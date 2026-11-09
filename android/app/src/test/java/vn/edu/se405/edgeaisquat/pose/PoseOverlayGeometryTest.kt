package vn.edu.se405.edgeaisquat.pose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PoseOverlayGeometryTest {
    @Test fun mapsPortraitImageWithHorizontalLetterboxing() {
        assertEquals(75f to 0f, mapPosePoint(0f, 0f, 100, 200, 250f, 200f))
        assertEquals(175f to 200f, mapPosePoint(1f, 1f, 100, 200, 250f, 200f))
    }

    @Test fun mapsLandscapeImageWithVerticalLetterboxing() {
        assertEquals(0f to 75f, mapPosePoint(0f, 0f, 200, 100, 200f, 250f))
        assertEquals(200f to 175f, mapPosePoint(1f, 1f, 200, 100, 200f, 250f))
    }

    @Test fun doesNotDrawOutsideImage() {
        assertNull(mapPosePoint(-0.1f, 0.5f, 100, 200, 250f, 200f))
        assertNull(mapPosePoint(0.5f, Float.NaN, 100, 200, 250f, 200f))
    }

    @Test fun restoresBufferCoordinatesForAllRotations() {
        fun check(expectedX: Float, expectedY: Float, rotation: Int, width: Int, height: Int) {
            val actual = requireNotNull(orientedToBufferPoint(.2f, .3f, width, height, rotation))
            assertEquals(expectedX, actual.first, .001f)
            assertEquals(expectedY, actual.second, .001f)
        }
        check(20f, 60f, 0, 100, 200)
        check(30f, 160f, 90, 200, 100)
        check(80f, 140f, 180, 100, 200)
        check(70f, 40f, 270, 200, 100)
        assertNull(orientedToBufferPoint(1.1f, .3f, 100, 200, 0))
    }
}
