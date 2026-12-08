package dev.cartridge.data.download

import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class ModelDownloadServiceTest {
    @Test
    fun emptyStartRemovesForegroundAndStopsInsteadOfRestarting() {
        val controller = Robolectric.buildService(ModelDownloadService::class.java).create()
        try {
            val service = controller.get()
            val result = service.onStartCommand(Intent(service, ModelDownloadService::class.java), 0, 1)
            shadowOf(Looper.getMainLooper()).idle()

            assertEquals(Service.START_NOT_STICKY, result)
            val shadow = shadowOf(service)
            assertTrue(shadow.isStoppedBySelf)
            assertTrue(shadow.isForegroundStopped)
            assertTrue(shadow.getNotificationShouldRemoved())
            val channel = service.getSystemService(NotificationManager::class.java).getNotificationChannel("model_downloads")
            assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
            assertFalse(channel.shouldVibrate())
        } finally {
            controller.destroy()
        }
    }
}
