package dev.roadvoice.yiluliao;

import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.browse.MediaBrowser.MediaItem;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager.RemoteUserInfo;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.service.media.MediaBrowserService;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class DriveService extends MediaBrowserService {
    private static final String ROOT = "car", TAB = "audio", EMPTY = "no_resume";
    private static final String START_BUTTON = "API_START", END_BUTTON = "API_STOP";
    private static final String STATUS = "state/api";
    private static final String MODEL = "GPT-Live 1.1";
    private static final String START = "开始 " + MODEL, STOP = "结束 " + MODEL;
    private final ClickGate gate = new ClickGate();
    private MediaSession session;
    private SharedPreferences prefs;
    private Bitmap wave, stop;
    private boolean shown, connected;

    @Override public void onCreate() {
        super.onCreate();
        wave = icon(R.drawable.wave);
        stop = icon(R.drawable.car_end);
        session = new MediaSession(this, "Yiluliao");
        session.setMediaButtonReceiver(null);
        session.setCallback(new Controls(), new Handler(Looper.getMainLooper()));
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY_FROM_MEDIA_ID)
                .setState(PlaybackState.STATE_NONE, 0, 0).build());
        prefs = Voice.prefs(this);
        prefs.registerOnSharedPreferenceChangeListener(changes);
        setSessionToken(session.getSessionToken());
        if (ApiService.active()) publish();
    }

    private boolean allowed(String pkg, int uid) {
        if (!ClickGate.HOST.equals(pkg)) return false;
        try {
            return getPackageManager().getPackageUid(ClickGate.HOST, 0) == uid;
        } catch (PackageManager.NameNotFoundException e) { return false; }
    }

    @Override public BrowserRoot onGetRoot(String pkg, int uid, Bundle hints) {
        if (!allowed(pkg, uid)) return null;
        if (hints != null && (hints.getBoolean(BrowserRoot.EXTRA_RECENT)
                || hints.getBoolean(BrowserRoot.EXTRA_SUGGESTED))) return new BrowserRoot(EMPTY, null);
        connected = true;
        return new BrowserRoot(ROOT, null);
    }

    @Override public void onLoadChildren(String parent, Result<List<MediaItem>> result) {
        if (ROOT.equals(parent)) {
            result.sendResult(Collections.singletonList(item(TAB, "车内语音", "", wave, MediaItem.FLAG_BROWSABLE)));
        } else if (!TAB.equals(parent)) {
            result.sendResult(Collections.emptyList());
        } else {
            boolean running = ApiService.active();
            // Keep both rows in place. A cached status row must never restart a call.
            result.sendResult(Arrays.asList(
                item(running ? STATUS : ClickGate.API_START, running ? MODEL : START,
                        ApiService.carStatus(this), wave, MediaItem.FLAG_PLAYABLE),
                item(ClickGate.API_STOP, STOP,
                        running ? "停止收音并断开本次会话" : "对话中可点按结束", stop, MediaItem.FLAG_PLAYABLE)));
        }
    }

    private MediaItem item(String id, String title, String subtitle, Bitmap icon, int flags) {
        return new MediaItem(new MediaDescription.Builder().setMediaId(id).setTitle(title)
                .setSubtitle(subtitle).setIconBitmap(icon).build(), flags);
    }

    private Bitmap icon(int res) {
        Bitmap b = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        Drawable d = getDrawable(res);
        d.setBounds(10,10,118,118);
        d.draw(new Canvas(b));
        return b;
    }

    // ApiService owns the audio. This session only mirrors its state on the car display.
    private void publish() {
        boolean running = ApiService.active();
        if (shown || running) {
            shown = true;
            session.setMetadata(new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, MODEL)
                    .putString(MediaMetadata.METADATA_KEY_MEDIA_ID, STATUS)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, ApiService.carStatus(this))
                    .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, wave).build());
            PlaybackState.Builder state = new PlaybackState.Builder()
                    .setActions(PlaybackState.ACTION_PLAY_FROM_MEDIA_ID);
            if (running) {
                boolean ready = ApiService.connected();
                state.setState(ready ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_CONNECTING,
                                PlaybackState.PLAYBACK_POSITION_UNKNOWN, ready ? 1f : 0f)
                        .addCustomAction(END_BUTTON, STOP, R.drawable.car_end);
            } else {
                state.setState(PlaybackState.STATE_STOPPED, 0, 0)
                        .addCustomAction(START_BUTTON, START, R.drawable.wave);
            }
            session.setPlaybackState(state.build());
            if (session.isActive() != running) session.setActive(running);
        }
        notifyChildrenChanged(TAB);
    }

    private final SharedPreferences.OnSharedPreferenceChangeListener changes = (p, key) -> {
        if (key == null || "vault_change".equals(key) || "api_state".equals(key)) publish();
    };

    private final class Controls extends MediaSession.Callback {
        @Override public void onCustomAction(String command, Bundle extras) {
            if (START_BUTTON.equals(command)) select(ClickGate.API_START);
            else if (END_BUTTON.equals(command)) select(ClickGate.API_STOP);
        }

        // No onPlay/onPrepare/onPlayFromSearch: opening or resuming must never start recording.
        @Override public void onPlayFromMediaId(String id, Bundle extras) { select(id); }

        private void select(String id) {
            RemoteUserInfo user = session.getCurrentControllerInfo();
            boolean fromAuto = user != null && allowed(user.getPackageName(), user.getUid());
            ClickGate.Action action = gate.take(id, fromAuto, connected,
                    ApiService.active(), SystemClock.elapsedRealtime());
            if (action == ClickGate.Action.START) {
                shown = true;
                // Start synchronously while the controller's temporary permission is valid.
                ApiService.startFromCar(DriveService.this);
            } else if (action == ClickGate.Action.STOP) {
                ApiService.end(DriveService.this);
            }
        }

        // Generic media commands can end a live session, but cannot create one.
        @Override public void onPause() { onStop(); }
        @Override public void onStop() {
            if (ApiService.active()) ApiService.end(DriveService.this);
        }
    }

    private void disconnect() {
        connected = false;
        if (ApiService.active()) ApiService.end(this);
    }
    @Override public boolean onUnbind(Intent intent) {
        disconnect();
        return super.onUnbind(intent);
    }
    @Override public void onDestroy() {
        prefs.unregisterOnSharedPreferenceChangeListener(changes);
        disconnect();
        session.setCallback(null);
        session.release();
        super.onDestroy();
    }
}
