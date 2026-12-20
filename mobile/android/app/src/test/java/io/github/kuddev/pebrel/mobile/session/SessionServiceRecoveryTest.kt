package io.github.kuddev.pebrel.mobile.session

import android.app.Service
import android.content.Intent
import android.net.ConnectivityManager
import android.os.Looper
import android.os.PowerManager
import androidx.test.core.app.ApplicationProvider
import io.github.kuddev.pebrel.mobile.PebrelApplication
import io.github.kuddev.pebrel.mobile.connection.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SessionServiceRecoveryTest {
    @Test fun retryingTailnetDoesNotOverrideExplicitBackgroundOptOut() {
        val app = ApplicationProvider.getApplicationContext<PebrelApplication>()
        shadowOf(app.getSystemService(ConnectivityManager::class.java)).setActiveNetworkInfo(null)
        try {
            SessionService.stop(app)
            while (shadowOf(app).nextStartedService != null) { }
            app.setTailnetEnabled(true)
            assertTrue(app.tailnet.state.value.enabled)
            assertFalse(app.sessions.background.serviceAllowed)
            assertNull(shadowOf(app).nextStartedService)
        } finally { app.tailnet.setEnabled(false) }
    }

    @Test fun switchingOffBackgroundSurvivesForegroundResumeWithTailnetEnabled() {
        val app = ApplicationProvider.getApplicationContext<PebrelApplication>()
        shadowOf(app.getSystemService(ConnectivityManager::class.java)).setActiveNetworkInfo(null)
        app.tailnet.setEnabled(true)
        try {
            SessionService.stop(app)
            while (shadowOf(app).nextStartedService != null) { /* discard earlier user actions */ }
            app.sessions.foregroundChanged(true)
            assertNull("An automatic resume must respect Keep sessions in background = off", shadowOf(app).nextStartedService)
            assertFalse(app.sessions.background.serviceRequested)
        } finally { app.tailnet.setEnabled(false); app.sessions.foregroundChanged(false); app.sessions.closeAll() }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun systemRecreationWaitsForSavedPairingsAndSubscribesWithoutActivity() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val app = ApplicationProvider.getApplicationContext<PebrelApplication>()
        val loaded = java.util.concurrent.CountDownLatch(1)
        val methods = java.util.concurrent.CopyOnWriteArrayList<String>()
        val profile = RelayProfile("wss://example.com", "recovered", "a".repeat(43), "PC")
        val notifications = app.getSystemService(android.app.NotificationManager::class.java)
        lateinit var desktopReceive: (JSONObject) -> Unit
        app.getSharedPreferences("pebrel_mobile", android.content.Context.MODE_PRIVATE).edit()
            .putString("desktop_transitions_relay:${profile.id}", """{"process":11,"panes":[[1,2,1]]}""").commit()
        val repository = SessionRepository(app, loadSavedRelays = {
            check(loaded.await(5, java.util.concurrent.TimeUnit.SECONDS)); listOf(profile)
        }) { object : DesktopTransport {
            lateinit var receive: (JSONObject) -> Unit
            override suspend fun open(allowInput: Boolean, receive: (JSONObject) -> Unit, disconnected: (Throwable?) -> Unit) {
                this.receive = receive
                desktopReceive = receive
                receive(JSONObject("""{"type":"mobile.ready","protocol":"pebrel.mobile.relay","version":1,"capabilities":{"input":true}}"""))
            }
            override fun send(frame: JSONObject) {
                val method = frame.getString("method")
                methods += method
                receive(JSONObject().put("id", frame.getString("id")).put("ok", true).put("result", JSONObject()))
                if (method == "events.subscribe") receive(JSONObject("""{"event":"runtime.snapshot","data":{"process_id":11,"windows":[{"id":1,"tabs":[{"label":"Recovered","panes":[{"id":2,"title":"Recovered","task_state":"idle"}]}]}]}}"""))
            }
            override fun close() = Unit
        } }
        // Replace the application-owned repository only in this process-recreation fixture.
        app.javaClass.getDeclaredField("sessions\$delegate").apply { isAccessible = true }.set(app, lazy { repository })
        repository.background.serviceRequested = true
        val controller = Robolectric.buildService(SessionService::class.java).create()
        val service = controller.get()
        try {
            assertEquals(Service.START_STICKY, service.onStartCommand(null, 0, 1))
            assertFalse(shadowOf(service).isStoppedBySelf)
            loaded.countDown()
            repeat(200) {
                shadowOf(Looper.getMainLooper()).idle(); runCurrent()
                if (repository.desktops.value.singleOrNull()?.status != "ready") withContext(Dispatchers.IO) { delay(5) }
            }
            assertEquals("Recovered", repository.desktops.value.single().panes.single().title)
            assertTrue(methods.contains("events.subscribe"))
            assertTrue(methods.none { it in setOf("pane.prompt", "pane.send_key", "tab.new") })
            assertFalse(shadowOf(service).isStoppedBySelf)
            val completed = JSONObject("""{"event":"runtime.snapshot","data":{"process_id":11,"windows":[{"id":1,"tabs":[{"label":"Recovered","panes":[{"id":2,"title":"Recovered","task_state":"finished","state_change_seq":2}]}]}]}}""")
            desktopReceive(completed)
            shadowOf(Looper.getMainLooper()).idle(); runCurrent()
            assertEquals("Recovered completion must notify without an Activity", 1, notifications.activeNotifications.count { it.id == 2 })
            notifications.activeNotifications.filter { it.id == 2 }.forEach { notifications.cancel(it.tag, it.id) }
            desktopReceive(completed)
            shadowOf(Looper.getMainLooper()).idle(); runCurrent()
            assertTrue("Replayed snapshot must not duplicate the notice", notifications.activeNotifications.none { it.id == 2 })
            val wakeLock = org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock()
            assertTrue(wakeLock.isHeld)
            advanceTimeBy(31_000); runCurrent()
            assertTrue("Idle computer must remain available for new task notifications", wakeLock.isHeld)
            repository.background.setAlwaysAwake(false)
            runCurrent(); advanceTimeBy(30_001); runCurrent()
            assertFalse("Explicit power saving still releases the lock", wakeLock.isHeld)
        } finally {
            loaded.countDown()
            service.onStartCommand(Intent(app, SessionService::class.java).setAction(SessionService.ACTION_EXIT), 0, 2)
            controller.destroy()
            Dispatchers.resetMain()
        }
    }

    @Test fun enabledTailnetWithoutAnOpenedPaneRetainsServiceAndRequestsSystemRecovery() {
        val app = ApplicationProvider.getApplicationContext<PebrelApplication>()
        shadowOf(app.getSystemService(ConnectivityManager::class.java)).setActiveNetworkInfo(null)
        app.tailnet.setEnabled(true)
        val controller = Robolectric.buildService(SessionService::class.java).create()
        val service = controller.get()
        try {
            val restart = service.onStartCommand(Intent(app, SessionService::class.java).setAction(SessionService.ACTION_START), 0, 1)
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse("Tailnet needs foreground ownership before a pane is opened", shadowOf(service).isStoppedBySelf)
            assertTrue(app.sessions.backgroundActive.value)
            assertEquals(Service.START_STICKY, restart)
            assertEquals("System recreation must recover without opening an Activity", Service.START_STICKY,
                service.onStartCommand(null, 0, 2))
        } finally {
            app.tailnet.setEnabled(false)
            controller.destroy()
        }
    }

    @Test fun explicitExitStopsTailnetAndDoesNotRequestRestart() {
        val app = ApplicationProvider.getApplicationContext<PebrelApplication>()
        shadowOf(app.getSystemService(ConnectivityManager::class.java)).setActiveNetworkInfo(null)
        app.tailnet.setEnabled(true)
        val controller = Robolectric.buildService(SessionService::class.java).create()
        val service = controller.get()
        try {
            val restart = service.onStartCommand(Intent(app, SessionService::class.java).setAction(SessionService.ACTION_EXIT), 0, 1)
            assertFalse(app.tailnet.state.value.enabled)
            assertFalse(app.sessions.backgroundActive.value)
            assertEquals(Service.START_NOT_STICKY, restart)
            assertTrue(shadowOf(service).isStoppedBySelf)
        } finally {
            app.tailnet.setEnabled(false)
            controller.destroy()
        }
    }
}
