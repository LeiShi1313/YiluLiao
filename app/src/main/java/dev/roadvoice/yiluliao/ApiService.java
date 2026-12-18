package dev.roadvoice.yiluliao;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * One authenticated car tap starts one call. Keep the launch token in memory
 * so a cancelled, expired or redelivered intent cannot open the microphone.
 * Service and media callbacks run on the main thread.
 */
public final class ApiService extends Service {
    private static final int NOTIFICATION = 1408;
    private static final String CHANNEL = "api_voice";
    private static final String START = "start", END = "end";
    private static final long LAUNCH_TIMEOUT = 8_000L;
    private static final long MAX_CALL = 10 * 60_000L, QUIET = 90_000L;
    private static final String OFF = "尚未开始";
    private static final String LISTENING = "正在聆听";
    private static final String SPEAKING = "正在回答，可随时打断";
    private static final String DENIED = "请停车后允许使用麦克风";
    private static final String NOTIFICATIONS = "请停车后开启一路聊的语音通知";
    private static final String NOT_SET = "请先在手机上配置 API";
    private static final String STARTING = "正在启动语音";
    private static final String DONE = "对话已结束";
    private static final String CANCELLED = "已取消启动";
    private static ApiService live;
    private static String state = OFF;
    private static long generation = SystemClock.elapsedRealtimeNanos();
    private static Launch pending;

    static boolean active() { return live!=null || pending!=null; }
    static long startedAt() { return live!=null && live.call!=null ? live.call.readyAt : 0; }
    static boolean connected() { return startedAt() != 0; }
    static String status(Context c) { return state; }
    static String lastIssue() {
        if (active() || OFF.equals(state) || DONE.equals(state) || CANCELLED.equals(state) ||
                NOT_SET.equals(state) || DENIED.equals(state) || NOTIFICATIONS.equals(state)) return null;
        return state;
    }

    private static void publish(Context c, String text) {
        state = text;
        SharedPreferences p = Voice.prefs(c);
        p.edit().putLong("api_state",p.getLong("api_state",0L)+1L).apply();
    }
    static String missing(Context c) {
        if (!ApiAccess.configured(c)) return NOT_SET;
        if (c.checkSelfPermission(Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
            return DENIED;
        if (Build.VERSION.SDK_INT>=33 &&
                c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            return NOTIFICATIONS;
        NotificationManager manager=c.getSystemService(NotificationManager.class);
        NotificationChannel channel=manager.getNotificationChannel(CHANNEL);
        if (!manager.areNotificationsEnabled() ||
                (channel!=null && channel.getImportance()==NotificationManager.IMPORTANCE_NONE))
            return NOTIFICATIONS;
        return null;
    }
    static String carStatus(Context c) {
        if (active()) return state;
        String problem=missing(c);
        if (problem!=null) return problem;
        return lastIssue()==null ? "点击开始语音对话" : state;
    }
    // Apply for while-in-use access synchronously in the authenticated media callback.
    static void startFromCar(DriveService car) {
        if (active()) return;
        String problem=missing(car);
        if (problem!=null) { publish(car,problem); return; }
        Launch request=new Launch(car);
        pending=request;
        try {
            Intent intent=new Intent(car,ApiService.class).setAction(START).putExtra("id",request.id);
            if (car.startForegroundService(intent)==null) throw new IllegalStateException();
            request.handler.postDelayed(request,LAUNCH_TIMEOUT);
            publish(car,STARTING);
        } catch (RuntimeException e) {
            clearPending();
            publish(car,startError(e));
        }
    }
    private static final class Launch implements Runnable {
        final long id=++generation;
        final long deadline=SystemClock.elapsedRealtime()+LAUNCH_TIMEOUT;
        final Context app;
        final Handler handler=new Handler(Looper.getMainLooper());
        Launch(Context c) { app=c.getApplicationContext(); }
        @Override public void run() {
            if (pending!=this) return;
            clearPending();
            publish(app,"语音启动超时，请重试");
        }
    }
    private static void clearPending() {
        if (pending!=null) pending.handler.removeCallbacks(pending);
        pending=null;
    }
    private static String startError(RuntimeException e) {
        if (e instanceof SecurityException) return "系统未允许后台使用麦克风，请停车后解锁重试";
        if (e instanceof IllegalStateException) return "系统限制后台启动，请停车后解锁重试";
        return "语音服务启动失败，请重试";
    }
    static void end(Context c) {
        if (pending!=null) {
            clearPending();
            publish(c,CANCELLED);
        } else if (live!=null) live.shutdown(DONE);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService auth = Executors.newSingleThreadExecutor();
    private AudioManager audio;
    private Call call;
    private boolean listening;
    private final BroadcastReceiver events = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            if (live==ApiService.this && AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction()))
                shutdown("音频设备已断开，对话结束");
        }
    };
    @Override public IBinder onBind(Intent i) { return null; }
    @Override public int onStartCommand(Intent i,int flags,int startId) {
        String action=i==null ? null : i.getAction();
        Launch request=pending;
        if (!START.equals(action) || request==null || i.getLongExtra("id",0)!=request.id) {
            if (live==this && END.equals(action)) end(this);
            else if (live==null && request==null) stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (SystemClock.elapsedRealtime()>=request.deadline) {
            request.run();
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        clearPending();
        String problem=missing(this);
        if (problem!=null) {
            publish(this,problem);
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        try {
            audio=getSystemService(AudioManager.class);
            NotificationChannel channel=new NotificationChannel(CHANNEL,"车载语音",NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
            startForeground(NOTIFICATION,notice(STARTING),ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
            IntentFilter filter=new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY);
            if (Build.VERSION.SDK_INT>=33) registerReceiver(events,filter,Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(events,filter);
            listening=true;
            live=this;
            begin();
        } catch (RuntimeException e) {
            shutdown(startError(e));
        }
        return START_NOT_STICKY;
    }
    private Notification notice(String text) {
        PendingIntent stop=PendingIntent.getService(this,1,new Intent(this,ApiService.class).setAction(END),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent home=PendingIntent.getActivity(this,0,new Intent(this,MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder n=new Notification.Builder(this,CHANNEL)
                .setSmallIcon(R.drawable.ic_voice_status)
                .setContentTitle("一路聊 · GPT-Live 1.1")
                .setContentText(text).setContentIntent(home).setOngoing(true)
                .setOnlyAlertOnce(true).setShowWhen(false).setCategory(Notification.CATEGORY_SERVICE);
        if (Build.VERSION.SDK_INT>=31) n.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        n.addAction(new Notification.Action.Builder(null,"结束对话",stop).build());
        return n.build();
    }
    private void update(String text) {
        if (live!=this) return;
        try {
            getSystemService(NotificationManager.class).notify(NOTIFICATION,notice(text));
        } catch (RuntimeException e) {
            shutdown("通知异常，语音已关闭"); return;
        }
        publish(this,text);
    }
    private boolean callInProgress() {
        int mode=audio.getMode();
        return mode==AudioManager.MODE_IN_CALL || mode==AudioManager.MODE_RINGTONE ||
                mode==AudioManager.MODE_IN_COMMUNICATION || mode==AudioManager.MODE_CALL_SCREENING ||
                mode==AudioManager.MODE_CALL_REDIRECT || mode==AudioManager.MODE_COMMUNICATION_REDIRECT;
    }
    private void begin() {
        if (callInProgress()) { shutdown("正在通话，请稍后再试"); return; }
        Call next=new Call();
        call=next;
        update("正在连接语音");
        if (call==next) next.connect();
    }
    private void cleanup() {
        Call previous=call;
        call=null; // invalidate even callbacks caused synchronously by close()
        if (previous!=null) previous.release();
    }
    private void shutdown(String message) {
        main.removeCallbacksAndMessages(null);
        cleanup();
        if (listening) { unregisterReceiver(events); listening=false; }
        if (live==this) live=null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
        publish(this,message);
    }
    @Override public void onDestroy() {
        main.removeCallbacksAndMessages(null);
        cleanup();
        auth.shutdownNow();
        if (listening) unregisterReceiver(events);
        if (live==this) { live=null; publish(this,OFF); }
        super.onDestroy();
    }

    // One fresh object per conversation. A late token, timer or audio callback
    // must never re-open a closed microphone or terminate a newer conversation.
    private final class Call implements RealtimeEngine.Listener {
        private Future<?> request;
        private RealtimeEngine rtc;
        private AudioFocusRequest focus;
        private Runnable stopWatching;
        private PowerManager.WakeLock lock;
        private long readyAt;
        private boolean answering;
        private final Runnable timeout=()->failed("连接超时，请重试");
        private final Runnable limit=()->failed("已满 10 分钟，对话结束");
        private final Runnable silent=()->failed("静默 90 秒，对话结束");
        void connect() {
            try {
                lock=getSystemService(PowerManager.class).newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK,"YiluLiao:Voice");
                lock.setReferenceCounted(false);
                lock.acquire(MAX_CALL+60_000L);
                main.postDelayed(timeout,40_000L);
                request=auth.submit(()->{
                    try {
                        String token=ApiAccess.bearer(getApplicationContext());
                        main.post(()->open(token));
                    } catch (Exception e) {
                        main.post(()->failed("连接失败，请检查网络和 API 配置"));
                    }
                });
            } catch (RuntimeException e) { failed("无法启动语音，请重试"); }
        }
        private void open(String token) {
            if (call!=this) return;
            if (token==null || token.isEmpty()) { failed(NOT_SET); return; }
            String problem=missing(ApiService.this);
            if (problem!=null) { shutdown(problem); return; }
            if (callInProgress()) { failed("通话中，语音已取消"); return; }
            try {
                AudioAttributes attr=new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
                focus=new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                        .setAudioAttributes(attr).setWillPauseWhenDucked(true)
                        .setOnAudioFocusChangeListener(change->{
                            if (change<0) failed("音频被打断，对话结束");
                        },main).build();
                if (audio.requestAudioFocus(focus)!=AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                    failed("音频被占用，请稍后重试"); return;
                }
                if (Build.VERSION.SDK_INT>=31) stopWatching=watchMode();
                rtc=new RealtimeEngine(getApplicationContext(),this);
                rtc.start(token);
            } catch (RuntimeException | LinkageError e) { failed("无法开启音频，请检查设备"); }
        }
        @android.annotation.TargetApi(31)
        private Runnable watchMode() {
            AudioManager.OnModeChangedListener change=mode->{
                if (call==this && callInProgress()) failed("通话中，语音已结束");
            };
            audio.addOnModeChangedListener(getMainExecutor(),change);
            return ()->audio.removeOnModeChangedListener(change);
        }
        @Override public void ready() {
            if (call!=this || readyAt!=0) return;
            main.removeCallbacks(timeout);
            readyAt=SystemClock.elapsedRealtime();
            main.postDelayed(limit,MAX_CALL);
            activity();
            update(LISTENING);
        }
        @Override public void speaking(boolean active) {
            if (call!=this || readyAt==0 || answering==active) return;
            answering=active;
            activity();
            update(active ? SPEAKING : LISTENING);
        }
        @Override public void activity() {
            if (call!=this || readyAt==0) return;
            main.removeCallbacks(silent);
            main.postDelayed(silent,QUIET);
        }
        @Override public void failed(String message) {
            if (call==this) shutdown(message);
        }
        void release() {
            main.removeCallbacks(timeout);
            main.removeCallbacks(limit);
            main.removeCallbacks(silent);
            if (request!=null) request.cancel(true);
            if (stopWatching!=null) try { stopWatching.run(); } catch (RuntimeException ignored) {}
            if (rtc!=null) try {rtc.close();} catch (RuntimeException | LinkageError ignored) {}
            if (focus!=null) try {audio.abandonAudioFocusRequest(focus);} catch (RuntimeException ignored) {}
            if (lock!=null && lock.isHeld()) lock.release();
        }
    }
}
