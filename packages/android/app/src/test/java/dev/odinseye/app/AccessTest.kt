package dev.odinseye.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessTest {
    @Test
    fun ownAppsAndSettingsAreOnlyViewed() {
        for (app in listOf("dev.odinseye.app", "dev.odinseye.app.dev", "com.android.settings")) {
            assertTrue(app, Access.isViewOnly(app))
            assertFalse(app, Access.isAlwaysPrivate(app))
        }
        assertFalse(Access.isViewOnly("com.android.chrome"))
    }

    @Test
    fun screensThatApproveAreNeverRead() {
        for (app in listOf("com.android.systemui", "com.google.android.packageinstaller", "com.google.android.permissioncontroller")) {
            assertTrue(app, Access.isAlwaysPrivate(app))
        }
    }
}
