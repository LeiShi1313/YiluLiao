package dev.roadvoice.yiluliao;

import android.Manifest;
import android.app.Application;
import android.app.KeyguardManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.content.Intent;
import android.media.AudioManager;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager.RemoteUserInfo;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Looper;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowPowerManager;

import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=36, manifest=Config.NONE)
public class ServiceTest {
    private Application app;
    private Car car;
    private ServiceController<ApiService> controller;
    private ApiService service;

    @Before public void prepare() throws Exception {
        ApiAccess.configured = true;
        ApiAccess.reject = false;
        ApiAccess.requests = 0;
        RealtimeEngine.autoReady = true;
        RealtimeEngine.opened = RealtimeEngine.closed = 0;
        RealtimeEngine.last = null;
        app = RuntimeEnvironment.getApplication();
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO,
                Manifest.permission.WAKE_LOCK, Manifest.permission.POST_NOTIFICATIONS);
        car = new Car();
        controller = Robolectric.buildService(ApiService.class).create();
        service = controller.get();
    }
    @After public void tearDown() {
        car.close();
        controller.destroy();
        assertFalse(ApiService.active());
        assertEquals(RealtimeEngine.opened, RealtimeEngine.closed);
    }
    private void await(BooleanSupplier condition) throws InterruptedException {
        // The auth executor is real. Only the service's main looper uses virtual time.
        for (int i=0; i<400 && !condition.getAsBoolean(); i++) {
            Thread.sleep(5);
            shadowOf(Looper.getMainLooper()).idle();
        }
        assertTrue(ApiService.status(app), condition.getAsBoolean());
    }
    private static void skip(int seconds) {
        shadowOf(Looper.getMainLooper()).idleFor(seconds, TimeUnit.SECONDS);
    }
    private void start() throws Exception {
        service.onStartCommand(car.start(), 0, 1);
        assertTrue(ApiService.status(app), ApiService.active());
    }
    private void connect() throws Exception {
        start();
        await(ApiService::connected);
    }

    @Test public void browseGenericPlaybackAndRetiredActionsCannotStart() throws Exception {
        assertNull(shadowOf(app).getNextStartedService());
        dispatch(car.session,car.uid,"PLAY",null);
        dispatch(car.session,car.uid+1,"PLAY_MEDIA_ID","api/start");
        dispatch(car.session,car.uid+1,"CUSTOM_ACTION","API_START");
        car.row("state/api");
        car.row("live/voice");
        car.action("VOICE_TAP");
        car.row("api/stop");
        assertNull(shadowOf(app).getNextStartedService());
        assertNull(shadowOf(app).getNextStartedActivity());
        assertFalse(ApiService.active());
        assertEquals(0, ApiAccess.requests);
    }
    @Test public void serviceIgnoresOrphanedOrRetiredIntents() throws Exception {
        service.onStartCommand(null,0,1);
        service.onStartCommand(new Intent("start").putExtra("id",1L),0,2);
        service.onStartCommand(new Intent("arm").putExtra("id",1L),0,3);
        assertFalse(ApiService.active());
        Intent start=car.start();
        service.onStartCommand(new Intent(start).setAction("arm"),0,4);
        assertEquals(0, ApiAccess.requests);
        ApiService.end(app);
        service.onStartCommand(start,0,5);
        assertFalse(ApiService.active());
        assertEquals(0, ApiAccess.requests);
    }
    @Test public void stopWhileConnectingInvalidatesLateCallbacks() throws Exception {
        RealtimeEngine.autoReady=false;
        start();
        await(() -> RealtimeEngine.opened==1);
        car.row("api/stop");
        RealtimeEngine.last.ready();
        RealtimeEngine.last.speaking(true);
        assertFalse(ApiService.active());
        assertFalse(ApiService.connected());
        assertFalse(ShadowPowerManager.getLatestWakeLock().isHeld());
        assertEquals(1,RealtimeEngine.closed);
    }
    @Test public void staleCallbacksAndDuplicateEndAreHarmless() throws Exception {
        connect();
        var stale = RealtimeEngine.last;
        ApiService.end(app);
        ApiService.end(app);
        assertEquals(1, RealtimeEngine.closed);
        skip(2);
        connect();
        stale.failed("stale");
        stale.ready();
        assertTrue(ApiService.connected());
        ApiService.end(app);
        ApiService.end(app);
        skip(1);
        assertFalse(ApiService.active());
        assertEquals(2, RealtimeEngine.opened);
    }
    @Test public void answeringUpdatesNotificationAndCarOnlyOnCurrentTurnChanges() throws Exception {
        connect();
        var listener = RealtimeEngine.last;
        var manager = shadowOf(app.getSystemService(NotificationManager.class));
        int id = shadowOf(service).getLastForegroundNotificationId();
        var prefs = Voice.prefs(app);
        long revision = prefs.getLong("api_state", 0);
        assertEquals("正在聆听", ApiService.status(app));
        listener.speaking(false);
        listener.speaking(true);
        listener.speaking(true);
        assertEquals(revision + 1, prefs.getLong("api_state", 0));
        assertEquals("正在回答，可随时打断", ApiService.status(app));
        assertEquals(ApiService.status(app), manager.getNotification(id).extras.getCharSequence(Notification.EXTRA_TEXT));
        listener.speaking(false);
        assertEquals(revision + 2, prefs.getLong("api_state", 0));
        assertEquals("正在聆听", ApiService.status(app));
        assertEquals(ApiService.status(app), manager.getNotification(id).extras.getCharSequence(Notification.EXTRA_TEXT));
        ApiService.end(app);
        skip(2);
        connect();
        revision = prefs.getLong("api_state", 0);
        listener.speaking(true);
        assertEquals(revision, prefs.getLong("api_state", 0));
        assertEquals("正在聆听", ApiService.status(app));
    }
    @Test public void quietAndAbsoluteLimitsBothApply() throws Exception {
        connect();
        skip(80);
        RealtimeEngine.last.activity();
        skip(70);
        assertTrue(ApiService.connected());
        skip(21);
        assertFalse(ApiService.active());
        skip(2);
        connect();
        for (int t=0; t<12; t++) {
            skip(50);
            RealtimeEngine.last.activity();
        }
        assertFalse(ApiService.active());
        assertTrue(shadowOf(service).isForegroundStopped());
    }
    @Test public void interruptionsCloseAndNeverAutoResume() throws Exception {
        connect();
        var audio = shadowOf(service.getSystemService(AudioManager.class));
        var focus = audio.getLastAudioFocusRequest();
        focus.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
        assertFalse(ApiService.active());
        assertSame(focus.audioFocusRequest, audio.getLastAbandonedAudioFocusRequest());
        focus.listener.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN);
        assertFalse(ApiService.active());
        skip(2);
        connect();
        app.sendBroadcast(new Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        skip(1);
        assertFalse(ApiService.active());
    }
    @Test public void failedAuthAndTimeoutStopService() throws Exception {
        ApiAccess.reject = true;
        start();
        await(() -> !ApiService.active());
        assertFalse(ApiService.status(app).contains("must not surface"));
        assertEquals(0, RealtimeEngine.opened);
        ApiAccess.reject = false;
        assertTrue(shadowOf(service).isForegroundStopped());
        assertFalse(ShadowPowerManager.getLatestWakeLock().isHeld());
        skip(2);
        RealtimeEngine.autoReady = false;
        start();
        await(() -> RealtimeEngine.opened == 1);
        skip(41);
        RealtimeEngine.last.ready();
        assertFalse(ApiService.active());
        assertTrue(shadowOf(service).isForegroundStopped());
    }
    private void dispatch(MediaSession session, int uid, String command, String arg) throws Exception {
        var type=Class.forName("android.media.session.MediaSession$CallbackMessageHandler");
        var what=type.getDeclaredField("MSG_"+command);
        what.setAccessible(true);
        var post=MediaSession.class.getDeclaredMethod("postToCallback",RemoteUserInfo.class,
                int.class,Object.class,Bundle.class);
        post.setAccessible(true);
        post.invoke(session,new RemoteUserInfo(ClickGate.HOST,123,uid),what.getInt(null),arg,null);
        shadowOf(Looper.getMainLooper()).idle();
    }
    private final class Car implements AutoCloseable {
        final ServiceController<DriveService> handle=Robolectric.buildService(DriveService.class).create();
        final MediaSession session;
        final int uid;
        Car() throws Exception {
            var pkg=new android.content.pm.PackageInfo();
            pkg.packageName=ClickGate.HOST;
            pkg.applicationInfo=new android.content.pm.ApplicationInfo();
            pkg.applicationInfo.packageName=pkg.packageName;
            pkg.applicationInfo.uid=17021;
            shadowOf(app.getPackageManager()).installPackage(pkg);
            uid=app.getPackageManager().getPackageUid(ClickGate.HOST,0);
            var field=DriveService.class.getDeclaredField("session");
            field.setAccessible(true);
            session=(MediaSession)field.get(handle.get());
            assertNotNull(handle.get().onGetRoot(ClickGate.HOST,uid,null));
        }
        void action(String name) throws Exception {
            dispatch(session,uid,"CUSTOM_ACTION",name);
        }
        void row(String name) throws Exception {
            dispatch(session,uid,"PLAY_MEDIA_ID",name);
        }
        Intent start() throws Exception {
            action("API_START");
            Intent intent=shadowOf(app).getNextStartedService();
            assertNotNull(ApiService.status(app),intent);
            assertEquals(ApiService.class.getName(),intent.getComponent().getClassName());
            return intent;
        }
        void unbind() { handle.get().onUnbind(new Intent()); }
        @Override public void close() { handle.destroy(); }
    }
    @Test public void explicitLockedCarStartOnlyOpensOneCall() throws Exception {
        var keyguard=shadowOf(app.getSystemService(KeyguardManager.class));
        var power=shadowOf(app.getSystemService(android.os.PowerManager.class));
        keyguard.setIsDeviceLocked(true);
        power.setIsInteractive(false);
        try {
            car.row("api/start");
            Intent intent=shadowOf(app).getNextStartedService();
            assertNotNull(intent);
            assertTrue(ApiService.active());
            assertFalse(ApiService.connected());
            assertEquals(0,ApiAccess.requests);
            skip(2);
            car.action("API_START");
            assertNull(shadowOf(app).getNextStartedService());
            service.onStartCommand(intent,0,1);
            await(ApiService::connected);
            assertEquals(1,RealtimeEngine.opened);
            assertTrue(app.getSystemService(KeyguardManager.class).isDeviceLocked());
            assertFalse(app.getSystemService(android.os.PowerManager.class).isInteractive());
            assertNull(shadowOf(app).getNextStartedActivity());
            car.action("API_STOP");
            assertFalse(ApiService.active());
            assertTrue(shadowOf(service).isForegroundStopped());
            assertFalse(ShadowPowerManager.getLatestWakeLock().isHeld());
            assertEquals(1,RealtimeEngine.closed);
            car.row("api/start");
            assertNull(shadowOf(app).getNextStartedService());
        } finally {
            keyguard.setIsDeviceLocked(false);
            power.setIsInteractive(true);
        }
    }
    @Test public void stopAndUnbindInvalidateQueuedDeliveries() throws Exception {
        var first=car.start();
        car.row("api/stop");
        assertFalse(ApiService.active());
        skip(2);
        var next=car.start();
        service.onStartCommand(first,0,1);
        assertEquals(0,ApiAccess.requests);
        assertTrue(ApiService.active());
        car.unbind();
        service.onStartCommand(next,0,2);
        skip(2);
        car.action("API_START");
        assertNull(shadowOf(app).getNextStartedService());
        assertFalse(ApiService.active());
        assertEquals(0,ApiAccess.requests);
    }
    @Test public void expiredOrUnauthorizedRequestNeverContactsEngine() throws Exception {
        var expired=car.start();
        skip(9);
        service.onStartCommand(expired,0,1);
        assertFalse(ApiService.active());
        assertTrue(ApiService.carStatus(app).contains("超时"));
        assertEquals(0,ApiAccess.requests);
        var request=car.start();
        ApiAccess.configured=false;
        service.onStartCommand(request,0,2);
        assertFalse(ApiService.active());
        skip(2);
        car.row("api/start");
        assertNull(shadowOf(app).getNextStartedService());
        assertEquals(0,ApiAccess.requests);
    }
    @Test public void carChecksCredentialsAndPermissionsBeforeAndAfterStart() throws Exception {
        ApiAccess.configured=false;
        car.action("API_START");
        assertTrue(ApiService.carStatus(app).contains("配置 API"));
        skip(2);
        ApiAccess.configured=true;
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO);
        car.action("API_START");
        assertTrue(ApiService.carStatus(app).contains("麦克风"));
        skip(2);
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO);
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS);
        car.row("api/start");
        assertTrue(ApiService.carStatus(app).contains("通知"));
        assertNull(shadowOf(app).getNextStartedService());
        skip(2);
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        var request=car.start();
        shadowOf(app).denyPermissions(Manifest.permission.RECORD_AUDIO);
        service.onStartCommand(request,0,1);
        assertFalse(ApiService.active());
        assertEquals(0,ApiAccess.requests);
    }
    @Test public void osRefusalShowsReasonWithoutRetry() throws Exception {
        shadowOf(service).setThrowInStartForeground(new SecurityException("sensitive"));
        service.onStartCommand(car.start(),0,1);
        assertFalse(ApiService.active());
        assertFalse(car.session.isActive());
        assertFalse(ApiService.carStatus(app).contains("sensitive"));
        assertTrue(ApiService.carStatus(app).contains("后台使用麦克风"));
        skip(90);
        assertNull(shadowOf(app).getNextStartedService());
        assertNull(shadowOf(app).getNextStartedActivity());
        assertEquals(0,ApiAccess.requests);
    }
    @Test public void unbindEndsCallWithoutResumptionOnReconnect() throws Exception {
        connect();
        car.unbind();
        assertFalse(ApiService.active());
        assertEquals(1,RealtimeEngine.closed);
        skip(2);
        assertNotNull(car.handle.get().onGetRoot(ClickGate.HOST,car.uid,null));
        assertNull(shadowOf(app).getNextStartedService());
        assertFalse(ApiService.active());
    }
    @Test public void mediaStateOffersOnlyEndWhileConnectedAndAllowsLaterTap() throws Exception {
        connect();
        car.row("api/start");
        assertEquals(1,RealtimeEngine.opened);
        assertTrue(car.session.isActive());
        // Robolectric has no remote media service to mirror this state into a controller.
        var state=MediaSession.class.getDeclaredField("mPlaybackState");
        state.setAccessible(true);
        var playback=(PlaybackState)state.get(car.session);
        assertEquals(PlaybackState.STATE_PLAYING,playback.getState());
        assertEquals(1,playback.getCustomActions().size());
        assertEquals("API_STOP",playback.getCustomActions().get(0).getAction());
        car.action("API_STOP");
        assertEquals(1,RealtimeEngine.closed);
        assertFalse(ApiService.active());
        assertFalse(car.session.isActive());
        car.row("api/start");
        assertFalse(ApiService.active());
        skip(2);
        connect();
        assertEquals(2,RealtimeEngine.opened);
        assertNull(shadowOf(app).getNextStartedActivity());
    }
    @Test public void genericPauseEndsCallAndReplayCannotStartAnother() throws Exception {
        Intent request=car.start();
        service.onStartCommand(request,0,1);
        await(ApiService::connected);
        service.onStartCommand(request,0,2);
        assertEquals(1,RealtimeEngine.opened);
        dispatch(car.session,car.uid,"PAUSE",null);
        assertFalse(ApiService.active());
        assertEquals(1,RealtimeEngine.closed);
        skip(2);
        dispatch(car.session,car.uid,"PLAY",null);
        service.onStartCommand(request,0,3);
        assertFalse(ApiService.active());
        assertNull(shadowOf(app).getNextStartedService());
        assertEquals(1,ApiAccess.requests);
    }
    @Test public void notificationCanOnlyEnd() throws Exception {
        connect();
        var manager = shadowOf(app.getSystemService(NotificationManager.class));
        int id = shadowOf(service).getLastForegroundNotificationId();
        var actions = manager.getNotification(id).actions;
        assertEquals(1, actions.length);
        assertEquals("结束对话", actions[0].title);
        Intent stop=shadowOf(actions[0].actionIntent).getSavedIntent();
        service.onStartCommand(stop, 0, 2);
        assertFalse(ApiService.active());
        assertTrue(shadowOf(service).isForegroundStopped());
        service.onStartCommand(stop, 0, 3);
        assertFalse(ApiService.active());
        assertEquals(1, RealtimeEngine.closed);
    }
}
