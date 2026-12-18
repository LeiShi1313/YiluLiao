package dev.roadvoice.yiluliao;
import android.os.Looper;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.annotation.Config;
import org.robolectric.*;
import org.json.JSONObject;
import static org.junit.Assert.*;
@RunWith(RobolectricTestRunner.class)
@Config(sdk=36,manifest=Config.NONE)
public class Check {
 @Test public void keyInput() {
    String fake = "placeholder" + "123456789";
    assertTrue(ApiAccess.valid("sk-proj-" + fake));
    assertFalse(ApiAccess.valid("ek_" + fake));
    assertFalse(ApiAccess.valid("sk-admin-" + fake));
    assertFalse(ApiAccess.valid("sk-" + fake + "\r\nheader"));
    assertFalse(ApiAccess.valid("Bearer " + fake));
    assertFalse(ApiAccess.valid("https://example.org/"));
    assertFalse(ApiAccess.valid(""));
 }
 @Test public void wire() throws Exception {
    String sdp="v=0\r\nm=audio 9 RTP/SAVPF 111\r\nm=application 9 UDP/DTLS/SCTP webrtc-datachannel\r\n";
    assertEquals("https://api.openai.com/v1/live/sessions",RealtimeEngine.ENDPOINT);
    JSONObject payload=RealtimeEngine.request(sdp);
    JSONObject session=payload.getJSONObject("session");
    assertEquals("gpt-live-1.1",session.getString("model"));
    assertFalse(session.getBoolean("store"));
    assertEquals("client",session.getJSONObject("delegation").getString("type"));
    assertEquals("marin",session.getJSONObject("audio").getJSONObject("output").getString("voice"));
    assertFalse(session.has("type"));
    assertFalse(session.getJSONObject("audio").has("input"));
    assertTrue(session.getString("instructions").contains("普通话"));
    assertEquals("webrtc",payload.getJSONObject("transport").getString("type"));
    assertEquals(sdp,payload.getJSONObject("transport").getString("sdp"));
    assertEquals(sdp,RealtimeEngine.answer(new JSONObject().put("session",new JSONObject().put("id","test"))
                 .put("transport",payload.getJSONObject("transport"))));
 }
 @Test public void refuseMissingChannel() throws Exception {
    JSONObject body=RealtimeEngine.request("v=0\r\nm=audio 9 test\r\n");
    assertThrows(org.json.JSONException.class,()->RealtimeEngine.answer(body));
 }
 @Test public void refuseOtherTransport() throws Exception {
    JSONObject body=RealtimeEngine.request("v=0\r\nm=audio 9 test\r\nm=application 9 test\r\n");
    body.getJSONObject("transport").put("type","sip");
    assertThrows(org.json.JSONException.class,()->RealtimeEngine.answer(body));
 }
 static class Probe implements RealtimeEngine.Listener {
    int failure;
    public void ready(){fail();}
    public void activity(){fail();}
    public void failed(String reason){assertSame(Looper.getMainLooper(),Looper.myLooper());assertFalse(reason.isEmpty()); failure++;}
 }
 @Test public void invalid() {
    Probe probe=new Probe();
    RealtimeEngine engine=new RealtimeEngine(RuntimeEnvironment.getApplication(),probe);
    engine.start("invalid\ninput");engine.start("");
    Shadows.shadowOf(Looper.getMainLooper()).idle();
    assertEquals(1,probe.failure);
    engine.close();engine.close();
 }
 @Test public void closed() {
    Probe probe=new Probe();
    RealtimeEngine engine=new RealtimeEngine(RuntimeEnvironment.getApplication(),probe);
    engine.start(null);engine.close();engine.close();engine.start(null);
    Shadows.shadowOf(Looper.getMainLooper()).idle();
    assertEquals(0,probe.failure);
 }
 @Test public void errors() {
    assertTrue(RealtimeEngine.httpError(401).contains("凭据"));
    assertTrue(RealtimeEngine.httpError(429).contains("余额"));
    assertTrue(RealtimeEngine.httpError(500).contains("服务"));
 }
}
