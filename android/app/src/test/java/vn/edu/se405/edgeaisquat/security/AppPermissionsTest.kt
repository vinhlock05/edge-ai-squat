package vn.edu.se405.edgeaisquat.security

import android.Manifest
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The app promises on-device processing. These tests read the MERGED manifest, because
 * libraries can add permissions that our own manifest never asks for (MediaPipe did).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppPermissionsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Suppress("DEPRECATION")
    private fun packageInfo(flags: Int) = context.packageManager.getPackageInfo(context.packageName, flags)

    @Test
    fun `app cannot open a network connection`() {
        val requested = packageInfo(PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty().toSet()

        assertFalse("INTERNET must stay removed", Manifest.permission.INTERNET in requested)
        assertFalse("ACCESS_NETWORK_STATE must stay removed", Manifest.permission.ACCESS_NETWORK_STATE in requested)
    }

    @Test
    fun `camera is the only system permission`() {
        val requested = packageInfo(PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()

        assertEquals(listOf(Manifest.permission.CAMERA), requested.filter { it.startsWith("android.permission.") })
    }

    @Test
    fun `library telemetry components are removed`() {
        val info = packageInfo(PackageManager.GET_SERVICES or PackageManager.GET_RECEIVERS)
        val names = info.services.orEmpty().map { it.name } + info.receivers.orEmpty().map { it.name }

        assertTrue(names.joinToString(), names.none { it.startsWith("com.google.android.datatransport") })
    }

    @Test
    fun `workout history is excluded from backup`() {
        assertEquals(0, context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
    }
}
