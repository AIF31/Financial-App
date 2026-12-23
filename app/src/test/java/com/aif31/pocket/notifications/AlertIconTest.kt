package com.aif31.pocket.notifications

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.aif31.pocket.R
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Android draws a status bar icon from its transparency alone, so the opaque launcher icon would show as a blob. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class AlertIconTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `movement and pace alerts use the status bar icon, on the lock screen too`() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        DetectedMovementNotifier(context).show("suggestion", DetectedMovementAlert("Gasto", "Tienda"))
        PaceAlertNotifier(context).show(PaceAlert("period", "pocket", PaceAlertLevel.AT_RISK, "Aviso", "Texto"))

        val posted = context.getSystemService(NotificationManager::class.java).activeNotifications.map { it.notification }
        assertEquals(2, posted.size)
        posted.forEach {
            assertEquals(R.drawable.ic_stat_pocket, it.icon())
            assertEquals(R.drawable.ic_stat_pocket, it.publicVersion.icon())
        }
    }

    private fun Notification.icon() = smallIcon.resId
}
