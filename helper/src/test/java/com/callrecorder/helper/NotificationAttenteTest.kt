package com.callrecorder.helper

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.ComponentName
import android.provider.Settings
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.callrecorder.core.Direction
import com.callrecorder.core.Recording
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** La notification « Appel enregistré » ne reste que tant que la file n'est pas vide. Données inventées. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationAttenteTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val context get() = ApplicationProvider.getApplicationContext<Application>()
    private var refuse = false
    private var sendMs = 0L

    @Before fun setUp() {
        AppLink.restart()
        AppLink.port = AppLink.Port(
            trusted = { true },
            send = { _, _, _ -> Thread.sleep(sendMs) },
            insert = { _, _ -> if (refuse) error("refusé") },
        )
        shadowOf(context).grantPermissions(
            Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.RECORD_AUDIO, Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS,
        )
        Settings.Secure.putString(
            context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ComponentName(context, CallAccessibilityService::class.java).flattenToString(),
        )
        val part = File(AppLink.pendingDir(context), "recording_1.m4a.part").apply { writeText("audio") }
        AppLink.enqueue(context, Recording("a", "Call.m4a", 1, 5_000, Direction.INCOMING), part, null)
        Notifications.showPending(context, false)
    }

    @After fun tearDown() = AppLink.restart()

    private fun shown() = shadowOf(context.getSystemService(NotificationManager::class.java)).allNotifications.size

    @Test fun remiseParLeServiceRetireLaNotification() {
        AppLink.deliver(context)
        assertEquals(0, shown())
    }

    @Test fun fileNonVideNotificationGardee() {
        refuse = true
        AppLink.deliver(context)
        assertEquals(1, shown())
    }

    @Test fun ouvertureSansRienEnAttenteRetireUneNotificationRestee() {
        AppLink.pendingDir(context).listFiles()!!.forEach { it.delete() }

        ActivityScenario.launch(HelperActivity::class.java).use {
            compose.waitUntil(10_000) { shown() == 0 }
        }
    }

    @Test fun journalRefuseLAvertissementLeDit() {
        shadowOf(context).denyPermissions(Manifest.permission.READ_CALL_LOG)
        refuse = true

        ActivityScenario.launch(HelperActivity::class.java).use {
            compose.onNodeWithText(context.getString(R.string.setup_call_log_warning), useUnmergedTree = true).assertExists()
        }
    }

    @Test fun journalAccordePasDAvertissement() {
        refuse = true

        ActivityScenario.launch(HelperActivity::class.java).use {
            compose.onNodeWithText(context.getString(R.string.setup_call_log_warning)).assertDoesNotExist()
        }
    }

    /** Le retour au premier plan relance la remise pendant que la première est en cours. */
    @Test fun ouvrirLeHelperRetireLaNotificationMemeSiLaRemiseDure() {
        sendMs = 700
        ActivityScenario.launch(HelperActivity::class.java).use {
            compose.waitUntil(10_000) { AppLink.pendingCount(context) == 0 }
            Thread.sleep(300)
            compose.waitForIdle()

            assertEquals(0, shown())
            compose.onNodeWithText(context.getString(R.string.status_ready_text)).assertExists()
        }
    }
}
