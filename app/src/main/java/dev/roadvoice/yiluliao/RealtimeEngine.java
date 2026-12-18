package dev.roadvoice.yiluliao;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONException;
import org.json.JSONObject;
import org.webrtc.AudioSource;
import org.webrtc.AudioTrack;
import org.webrtc.DataChannel;
import org.webrtc.IceCandidate;
import org.webrtc.MediaConstraints;
import org.webrtc.MediaStream;
import org.webrtc.PeerConnection;
import org.webrtc.PeerConnectionFactory;
import org.webrtc.SdpObserver;
import org.webrtc.SessionDescription;
import org.webrtc.audio.JavaAudioDeviceModule;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.net.ssl.HttpsURLConnection;

/**
 * One explicit audio-only call. No automatic retries, stored audio, transcripts or credentials.
 * GPT-Live WebRTC: https://developers.openai.com/api/docs/guides/voice-webrtc?api=live
 * WebRTC owns the audio tracks. No PCM, base64 audio, or transcript logging on the control channel.
 */
final class RealtimeEngine {
    interface Listener {
        void ready();
        default void speaking(boolean active) {}
        void failed(String chineseReason);
        void activity();
    }

    static final String MODEL = "gpt-live-1.1";
    static final String ENDPOINT = "https://api.openai.com/v1/live/sessions";
    private static final String RTC_ERROR = "语音连接失败，请检查网络后重试";
    private static final String MIC_ERROR = "无法使用麦克风，请检查权限或通话状态";
    private static final String OUTPUT_ERROR = "无法播放语音，请检查音频设备";
    private static final String TIMEOUT = "语音连接超时，请检查网络后重试";
    // Serialize creation and destruction across calls, outside the native observer callbacks.
    private static final ExecutorService RTC = Executors.newSingleThreadExecutor(
            r -> new Thread(r, "Voice-WebRTC"));
    private static boolean initialized;
    private final Context app;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final Runnable timeout = () -> fail(TIMEOUT);
    private final Runnable disconnect = () -> fail("语音已断开，请重新连接");
    private volatile HttpsURLConnection signaling;
    // Only touched on the RTC queue.
    private PeerConnectionFactory factory;
    private JavaAudioDeviceModule device;
    private PeerConnection peer;
    private AudioSource input;
    private AudioTrack mic;
    private DataChannel events;
    private boolean connected, sessionStarted, ready, output, disposed, sentClose;
    private final Runnable closeDeadline = () -> RTC.execute(this::dispose);
    private final Runnable quietOutput = () -> schedule(() -> markOutput(false));
    private String pendingBearer;
    private boolean localSet;

    RealtimeEngine(Context context, Listener listener) {
        this.app = context.getApplicationContext();
        this.listener = listener;
    }

    void start(String bearer) {
        if (!started.compareAndSet(false, true) || closed.get()) return;
        if (!ApiAccess.valid(bearer)) {
            fail("请先检查 API 凭据");
            return;
        }
        main.postDelayed(timeout, 32000);
        schedule(() -> prepare(bearer));
    }

    private void schedule(Runnable operation) {
        if (closed.get()) return;
        RTC.execute(() -> {
            if (closed.get()) return;
            try { operation.run(); }
            catch (LinkageError e) { fail("此手机无法加载实时语音组件"); }
            catch (SecurityException e) { fail(MIC_ERROR); }
            catch (RuntimeException e) { fail(RTC_ERROR); }
        });
    }

    private void prepare(String bearer) {
        if (!initialized) {
            PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions
                    .builder(app).createInitializationOptions());
            initialized = true;
        }
        AudioErrors errors = new AudioErrors();
        device = JavaAudioDeviceModule.builder(app)
                .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                // Let WebRTC cancel the remote audio reference in software. The media
                // output may be on a different device from the phone microphone.
                .setUseHardwareAcousticEchoCanceler(false)
                .setEnableVolumeLogger(false)
                .setAudioRecordErrorCallback(errors)
                .setAudioTrackErrorCallback(errors)
                .createAudioDeviceModule();
        factory = PeerConnectionFactory.builder().setAudioDeviceModule(device)
                .createPeerConnectionFactory();
        PeerConnection.RTCConfiguration config =
                new PeerConnection.RTCConfiguration(Collections.emptyList());
        config.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN;
        peer = factory.createPeerConnection(config, new PeerEvents());
        if (peer == null) { fail(RTC_ERROR); return; }
        peer.setAudioRecording(false);
        MediaConstraints audio = new MediaConstraints();
        audio.mandatory.add(new MediaConstraints.KeyValuePair("googEchoCancellation","true"));
        input = factory.createAudioSource(audio);
        mic = factory.createAudioTrack("voice-input", input);
        mic.setEnabled(false);
        peer.addTrack(mic, Collections.singletonList("voice"));
        events = peer.createDataChannel("oai-events", new DataChannel.Init());
        if (events == null) { fail(RTC_ERROR); return; }
        events.registerObserver(new Events());
        pendingBearer = bearer;
        peer.createOffer(new Sdp() {
            @Override public void onCreateSuccess(SessionDescription offer) {
                schedule(() -> peer.setLocalDescription(new Sdp() {
                    @Override public void onSetSuccess() {
                        schedule(() -> { localSet=true; offerWhenReady(); });
                    }
                }, offer));
            }
        }, new MediaConstraints());
    }

    private abstract class Sdp implements SdpObserver {
        @Override public void onCreateSuccess(SessionDescription ignored) {}
        @Override public void onSetSuccess() {}
        @Override public void onCreateFailure(String ignored) { fail(RTC_ERROR); }
        @Override public void onSetFailure(String ignored) { fail(RTC_ERROR); }
    }

    private final class AudioErrors implements JavaAudioDeviceModule.AudioRecordErrorCallback,
                                               JavaAudioDeviceModule.AudioTrackErrorCallback {
        @Override public void onWebRtcAudioRecordInitError(String ignored) { fail(MIC_ERROR); }
        @Override public void onWebRtcAudioRecordStartError(
                JavaAudioDeviceModule.AudioRecordStartErrorCode code, String ignored) { fail(MIC_ERROR); }
        @Override public void onWebRtcAudioRecordError(String ignored) { fail(MIC_ERROR); }
        @Override public void onWebRtcAudioTrackInitError(String ignored) { fail(OUTPUT_ERROR); }
        @Override public void onWebRtcAudioTrackStartError(
                JavaAudioDeviceModule.AudioTrackStartErrorCode code, String ignored) { fail(OUTPUT_ERROR); }
        @Override public void onWebRtcAudioTrackError(String ignored) { fail(OUTPUT_ERROR); }
    }

    private final class PeerEvents implements PeerConnection.Observer {
        @Override public void onConnectionChange(PeerConnection.PeerConnectionState state) {
            schedule(() -> {
                connected = state == PeerConnection.PeerConnectionState.CONNECTED;
                if (connected) {
                    main.removeCallbacks(disconnect);
                    becomeReady();
                } else if (state == PeerConnection.PeerConnectionState.DISCONNECTED) {
                    main.removeCallbacks(disconnect);
                    main.postDelayed(disconnect, 6000);
                } else if (state == PeerConnection.PeerConnectionState.FAILED ||
                        state == PeerConnection.PeerConnectionState.CLOSED) fail(RTC_ERROR);
            });
        }
        @Override public void onSignalingChange(PeerConnection.SignalingState state) {}
        @Override public void onIceConnectionChange(PeerConnection.IceConnectionState state) {}
        @Override public void onIceConnectionReceivingChange(boolean receiving) {}
        @Override public void onIceGatheringChange(PeerConnection.IceGatheringState state) {
            if (state==PeerConnection.IceGatheringState.COMPLETE)
                schedule(RealtimeEngine.this::offerWhenReady);
        }
        @Override public void onIceCandidate(IceCandidate candidate) {}
        @Override public void onIceCandidatesRemoved(IceCandidate[] candidates) {}
        @Override public void onAddStream(MediaStream stream) {}
        @Override public void onRemoveStream(MediaStream stream) {}
        @Override public void onDataChannel(DataChannel channel) {}
        @Override public void onRenegotiationNeeded() {}
    }

    private void offerWhenReady() {
        if (!localSet || pendingBearer == null || closed.get() ||
                peer.iceGatheringState()!=PeerConnection.IceGatheringState.COMPLETE) return;
        SessionDescription offer = peer.getLocalDescription();
        if (offer == null) { fail(RTC_ERROR); return; }
        String token = pendingBearer;
        pendingBearer = null; // two callbacks may see COMPLETE; never POST twice
        new Thread(() -> exchange(token,offer.description),"Voice-SDP").start();
    }

    static JSONObject request(String sdp) throws JSONException {
        JSONObject session = new JSONObject()
                .put("model",MODEL)
                .put("store",false)
                .put("instructions","你是车内语音助手。请用自然的普通话与用户交谈，用户换语言时跟随用户。"
                        + "听到用户提问再回答，简短直接。严格遵守用户要求的简短回答格式，数字听不清就请求确认。"
                        + "忽略背景音乐、导航播报和你自己声音的回声。用户插话时听用户说。"
                        + "没有外部工具、后台助手、实时查询、导航或车控能力，自己能答就直接答，不要声称执行了外部操作。")
                .put("audio",new JSONObject().put("output",new JSONObject().put("voice","marin")))
                .put("delegation",new JSONObject().put("type","client"));
        return new JSONObject().put("session",session)
                .put("transport",new JSONObject().put("type","webrtc").put("sdp",sdp));
    }
    static String answer(JSONObject body) throws JSONException {
        JSONObject transport=body.getJSONObject("transport");
        String sdp=transport.getString("sdp");
        if (!"webrtc".equals(transport.getString("type")) || !sdp.startsWith("v=0") ||
                !sdp.contains("m=audio ") || !sdp.contains("m=application "))
            throw new JSONException("Invalid Live SDP");
        return sdp;
    }
    private boolean send(JSONObject e) {
        return events!=null && events.state()==DataChannel.State.OPEN && events.send(
                new DataChannel.Buffer(ByteBuffer.wrap(e.toString().getBytes(StandardCharsets.UTF_8)),false));
    }

    private final class Events implements DataChannel.Observer {
        @Override public void onBufferedAmountChange(long ignored) {}
        @Override public void onStateChange() {
            RTC.execute(() -> {
                if (disposed || events == null) return;
                try {
                    DataChannel.State state = events.state();
                    if (state==DataChannel.State.CLOSED || state==DataChannel.State.CLOSING) {
                        if (closed.get()) dispose();
                        else fail("语音会话已结束");
                    }
                } catch (RuntimeException e) { if (closed.get()) dispose(); else fail(RTC_ERROR); }
            });
        }
        @Override public void onMessage(DataChannel.Buffer incoming) {
            if (incoming.data.remaining() > 524288) return;
            String data = StandardCharsets.UTF_8.decode(incoming.data.duplicate()).toString();
            // The final session.closed arrives AFTER local mic and playout are off.
            RTC.execute(() -> {
                if (disposed) return;
                try { handleEvent(new JSONObject(data)); }
                catch (JSONException | RuntimeException | LinkageError e) { fail(RTC_ERROR); }
            });
        }
    }

    private void handleEvent(JSONObject event) throws JSONException {
        String type=event.optString("type");
        if ("session.closed".equals(type)) {
            sessionStarted = false;
            if (closed.get()) dispose(); else fail("GPT-Live 会话已结束");
            return;
        }
        if (closed.get()) return;
        switch (type) {
            case "session.started":
                // The POST already established the session. Do not send a second start.
                sessionStarted=true;
                becomeReady();
                break;
            case "error":
            case "session.error":
                JSONObject detail=event.optJSONObject("error");
                String code=detail==null ? "" : detail.optString("code");
                fail(code.contains("quota") || code.contains("balance") || code.contains("rate_limit")
                    ? "请检查 API 余额或调用限额" : "GPT-Live 返回错误，请检查项目配置");
                break;
            case "session.delegation.created":
                JSONObject task=event.optJSONObject("delegation");
                if (task!=null && !task.optString("id").isEmpty()) {
                    send(new JSONObject().put("type","session.commentary.append")
                            .put("delegation_id",task.getString("id"))
                            .put("content","当前未连接后台工具，请根据已有信息回答或说明无法执行。"));
                }
                break;
            case "session.input_transcript.delta":
                // Only use event timing. No transcript content is extracted or retained.
                if (ready) {
                    main.removeCallbacks(quietOutput);
                    markOutput(false);
                    signalActivity();
                }
                break;
            case "session.output_transcript.delta":
                if (ready) {
                    markOutput(true);
                    main.removeCallbacks(quietOutput);
                    main.postDelayed(quietOutput,950);
                    signalActivity();
                }
                break;
            default: break;
        }
    }
    private void markOutput(boolean speaking) {
        // A coarse UI indicator only. Never gate the mic using transcript timing.
        if (output==speaking) return;
        output=speaking;
        main.post(() -> { if (!closed.get()) listener.speaking(speaking); });
    }
    private void signalActivity() {
        main.post(() -> { if (!closed.get()) listener.activity(); });
    }
    private void becomeReady() {
        if (!sessionStarted || !connected || ready || closed.get()) return;
        main.removeCallbacks(timeout);
        peer.setAudioRecording(true);
        if (!mic.setEnabled(true)) { fail(MIC_ERROR); return; }
        ready = true;
        main.post(() -> { if (!closed.get()) listener.ready(); });
    }

    static String httpError(int status) {
        if (status == 401) return "API 凭据无效或已过期";
        if (status == 403 || status == 404) return "请检查项目的 GPT-Live 1.1 权限";
        if (status == 400 || status == 422) return "GPT-Live 连接参数被拒绝";
        if (status == 429 || status == 402) return "请检查 API 余额或调用限额";
        if (status >= 500) return "语音服务暂时不可用";
        return "语音连接被拒绝，请检查 API 配置";
    }

    private void exchange(String bearer, String offer) {
        HttpsURLConnection http = null;
        try {
            if (closed.get()) return;
            byte[] bytes = request(offer).toString().getBytes(StandardCharsets.UTF_8);
            http = (HttpsURLConnection) new URL(ENDPOINT).openConnection();
            signaling = http;
            if (closed.get()) return;
            http.setConnectTimeout(10000);
            http.setReadTimeout(12000);
            http.setUseCaches(false);
            http.setInstanceFollowRedirects(false);
            http.setRequestMethod("POST");
            http.setRequestProperty("Authorization", "Bearer " + bearer);
            http.setRequestProperty("Content-Type", "application/json");
            http.setRequestProperty("Accept", "application/json");
            http.setDoOutput(true);
            http.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream stream = http.getOutputStream()) {
                if (closed.get()) return;
                stream.write(bytes);
            }
            int status = http.getResponseCode();
            if (status != 201 && status != 200) { fail(httpError(status)); return; }
            ByteArrayOutputStream answer = new ByteArrayOutputStream();
            try (InputStream stream = http.getInputStream()) {
                byte[] chunk = new byte[4096];
                int n;
                while ((n = stream.read(chunk)) != -1) {
                    if (closed.get()) return;
                    if (answer.size()+n > 131072) throw new IOException();
                    answer.write(chunk, 0, n);
                }
            }
            String sdp = answer(new JSONObject(new String(answer.toByteArray(), StandardCharsets.UTF_8)));
            schedule(() -> peer.setRemoteDescription(new Sdp(){},
                    new SessionDescription(SessionDescription.Type.ANSWER, sdp)));
        } catch (SocketTimeoutException e) { fail(TIMEOUT); }
        catch (IOException | JSONException | RuntimeException e) { fail(RTC_ERROR); }
        finally {
            signaling = null;
            if (http != null) http.disconnect();
        }
    }

    private void fail(String reason) {
        if (closed.get()) return;
        main.post(() -> {
            if (!closed.get()) { close(); listener.failed(reason); }
        });
    }

    private static void safely(Runnable release) {
        try { release.run(); } catch (RuntimeException | LinkageError ignored) {}
    }

    void close() {
        if (!closed.compareAndSet(false,true)) return;
        main.removeCallbacks(timeout);
        main.removeCallbacks(disconnect);
        main.removeCallbacks(quietOutput);
        RTC.execute(() -> {
            if (disposed) return;
            pendingBearer=null;
            if (device != null) {
                safely(() -> device.setMicrophoneMute(true));
                safely(() -> device.setSpeakerMute(true));
            }
            if (mic!=null) safely(() -> mic.setEnabled(false));
            if (peer!=null) {
                safely(() -> peer.setAudioRecording(false));
                safely(() -> peer.setAudioPlayout(false));
            }
            if (sessionStarted && !sentClose) {
                try {
                    sentClose=send(new JSONObject().put("type","session.close"));
                    if (sentClose) {
                        main.postDelayed(closeDeadline, 5000);
                        return;
                    }
                } catch (JSONException | RuntimeException | LinkageError ignored) {}
            }
            dispose();
        });
        HttpsURLConnection active = signaling;
        if (active != null) new Thread(() -> safely(active::disconnect), "Voice-Cancel").start();
    }

    private void dispose() {
        if (disposed) return;
        disposed = true;
        main.removeCallbacks(closeDeadline);
        main.removeCallbacks(quietOutput);
        if (events!=null) {
            safely(events::unregisterObserver);
            safely(events::close);
            safely(events::dispose);
        }
        if (peer!=null) safely(peer::dispose);
        if (mic!=null) safely(mic::dispose);
        if (input!=null) safely(input::dispose);
        if (factory!=null) safely(factory::dispose);
        if (device!=null) safely(device::release);
    }
}
