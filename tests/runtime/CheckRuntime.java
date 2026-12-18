package inspect;
import android.app.*;
import android.content.pm.*;
import android.media.browse.MediaBrowser.MediaItem;
import android.media.session.MediaSession;
import android.media.session.MediaSessionManager.RemoteUserInfo;
import android.service.media.MediaBrowserService;
import android.os.Bundle;
import android.graphics.*;
import android.view.*;
import android.widget.*;
import java.util.List;
import java.util.ArrayList;
import java.io.FileOutputStream;
import org.junit.runner.RunWith;
import org.junit.Test;
import org.robolectric.*;
import org.robolectric.annotation.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;
import dev.roadvoice.yiluliao.DriveService;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=36,qualifiers="zh-rCN-w412dp-h892dp-port-xhdpi",shadows={CheckRuntime.ResultShadow.class})
public class CheckRuntime {
    private static final String APP = "dev.roadvoice.yiluliao";
    private static final String HOST = "com.google.android.projection.gearhead";
    private void collect(View v, List<TextView> texts,List<ScrollView> scrolls) {
        if(v.getVisibility()!=View.VISIBLE)return;
        if(v instanceof TextView t)texts.add(t);
        if(v instanceof ScrollView s)scrolls.add(s);
        if(v instanceof ViewGroup g)for(int i=0;i<g.getChildCount();i++)collect(g.getChildAt(i),texts,scrolls);
    }
    private void render(View v,String name) throws Exception {
        // Lay out the current screen after any permission or key changes.
        v.measure(View.MeasureSpec.makeMeasureSpec(v.getWidth(),View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(v.getHeight(),View.MeasureSpec.EXACTLY));
        v.layout(0,0,v.getWidth(),v.getHeight());
        Bitmap b=Bitmap.createBitmap(v.getWidth(),v.getHeight(),Bitmap.Config.ARGB_8888);
        v.draw(new Canvas(b));
        try(var out=new FileOutputStream(name+".png")){
            assertTrue(b.compress(Bitmap.CompressFormat.PNG,100,out));
        }
        b.recycle();
    }
    private void inspectUI(String name) throws Exception {
        var clazz=Class.forName(APP+".MainActivity").asSubclass(Activity.class);
        try(var ctrl=Robolectric.buildActivity(clazz)){
            ctrl.setup();
            Activity a=ctrl.get();
            assertFalse(a.isFinishing());
            assertEquals(APP,a.getPackageName());
            assertNull("no launch on setup",shadowOf(a.getApplication()).getNextStartedActivity());
            View r=a.getWindow().getDecorView();
            assertTrue(r.isShown()&&r.getWidth()>0&&r.getHeight()>0);
            List<TextView> texts=new ArrayList<>();
            List<ScrollView> scrolls=new ArrayList<>();
            collect(r,texts,scrolls);
            render(r,name);
            System.out.println(name+": "+r.getWidth()+"x"+r.getHeight()+" pixels, "+texts.size()+" text views");
            if(!scrolls.isEmpty()&&scrolls.get(0).canScrollVertically(1)){
                var sv=scrolls.get(0);
                sv.scrollTo(0,sv.getChildAt(0).getHeight());
                render(r,name+"-bottom");
                sv.scrollTo(0,0);
            }
            for(TextView t:texts) {
                String txt=t.getText().toString();
                if(t.getLayout()!=null && t.getLayout().getHeight()>t.getHeight()-t.getPaddingTop()-t.getPaddingBottom()+1)System.out.println("Check clipping "+txt);
                if(name.equals("screen"))System.out.println(txt);
            }
            for(String label : List.of("配置 API 密钥","GPT-Live 1.1","费用说明","连接指南")) {
                assertTrue("phone label "+label,texts.stream().anyMatch(t->label.contentEquals(t.getText())));
            }
        }
    }
    @Test public void normalPhone() throws Exception {inspectUI("screen");}
    @Test @Config(qualifiers="zh-rCN-w360dp-h740dp-port-xhdpi")
    public void narrowPhone() throws Exception {inspectUI("narrow");}
    private List<TextView> visible(Activity a) {
        List<TextView> texts=new ArrayList<>();
        collect(a.getWindow().getDecorView(),texts,new ArrayList<>());
        return texts;
    }
    private void expect(Activity a,String label) {
        assertTrue("visible label "+label,visible(a).stream().anyMatch(t->label.contentEquals(t.getText())));
    }
    private void tap(Activity a,String name) {
        View v=visible(a).stream().filter(t->name.contentEquals(t.getText())).findFirst().orElseThrow();
        while(v!=null&&!v.isClickable())v=v.getParent() instanceof View parent ? parent : null;
        assertNotNull("click handler "+name,v);
        assertTrue(v.performClick());
        shadowOf(android.os.Looper.getMainLooper()).idle();
    }
    private AlertDialog dialog() {
        AlertDialog dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull(dialog);
        assertTrue(dialog.isShowing());
        return dialog;
    }
    private void assertNoLaunch() {
        var app=shadowOf(RuntimeEnvironment.getApplication());
        assertNull("no external activity",app.getNextStartedActivity());
        assertNull("no voice service",app.getNextStartedService());
    }

    @Test public void setupAndLegacyCleanup() throws Exception {
        var prefs=RuntimeEnvironment.getApplication().getSharedPreferences("local",0);
        prefs.edit().putInt("route",5).putBoolean("two_modes",true).putString("bridge","old")
                .putString("sound","old").putString("connected","old").apply();
        var clazz=Class.forName(APP+".MainActivity").asSubclass(Activity.class);
        try(var ctrl=Robolectric.buildActivity(clazz)){
            ctrl.setup();
            Activity a=ctrl.get();
            assertTrue("clear retired settings",prefs.getAll().isEmpty());
            noExperiments(a);
            assertNoLaunch();
            tap(a,"连接指南");
            var guide=dialog();
            String instructions=shadowOf(guide).getMessage().toString();
            assertTrue(instructions.contains("Android Auto"));
            assertTrue(instructions.contains("开始 GPT-Live 1.1"));
            assertTrue(instructions.contains("结束 GPT-Live 1.1"));
            guide.dismiss();
            assertNoLaunch();
            expect(a,"GPT-Live 1.1");
            expect(a,"Android Auto");
            tap(a,"费用说明");
            var fees=dialog();
            String terms=shadowOf(fees).getMessage().toString();
            assertTrue(terms.contains("0.05 美元"));
            assertTrue(terms.contains("15 秒"));
            assertTrue(terms.contains("OpenAI 账单"));
            fees.dismiss();
            assertNoLaunch();
            tap(a,"配置 API 密钥");
            var key=dialog();
            int flags=key.getWindow().getAttributes().flags;
            assertNotEquals("protect the key dialog",0,flags & WindowManager.LayoutParams.FLAG_SECURE);
            List<TextView> fields=new ArrayList<>();
            collect(key.getWindow().getDecorView(),fields,new ArrayList<>());
            EditText field=(EditText)fields.stream().filter(t->t instanceof EditText).findFirst().orElseThrow();
            assertFalse(field.isSaveEnabled());
            assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS,field.getImportantForAutofill());
            field.setText("not an API key");
            key.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            assertTrue(key.isShowing());
            assertNotNull(field.getError());
            assertFalse(a.getSharedPreferences("api_private",0).contains("encrypted"));
            key.dismiss();
            assertNoLaunch();
            noExperiments(a);
        }
    }

    private void noExperiments(Activity a) {
        for (var view:visible(a)) {
            String text=view.getText().toString();
            for (String removed:List.of("试聊","待命","系统助理","API 语音","试音","调试")) {
                assertFalse(text,text.contains(removed));
            }
        }
    }

    @Test public void permissionsAreNotConsentToStart() throws Exception {
        var app=RuntimeEnvironment.getApplication();
        app.getSharedPreferences("local",0).edit().putInt("route",6).apply();
        // Only a marker for configured(). Never decrypt or send a credential.
        var vault=app.getSharedPreferences("api_private",0);
        vault.edit().putString("encrypted","placeholder").apply();
        String mic=android.Manifest.permission.RECORD_AUDIO;
        String notifications=android.Manifest.permission.POST_NOTIFICATIONS;
        shadowOf(app).denyPermissions(mic,notifications);
        var clazz=Class.forName(APP+".MainActivity").asSubclass(Activity.class);
        try(var ctrl=Robolectric.buildActivity(clazz)){
            ctrl.setup();
            Activity a=ctrl.get();
            assertNull(shadowOf(a).getLastRequestedPermission());
            expect(a,"管理 API 密钥");
            render(a.getWindow().getDecorView(),"screen-permissions");
            tap(a,"允许麦克风和通知");
            var request=shadowOf(a).getLastRequestedPermission();
            assertNotNull(request);
            assertArrayEquals(new String[]{mic,notifications},request.requestedPermissions);
            var permissionUi=shadowOf(app).getNextStartedActivity();
            assertNotNull(permissionUi);
            assertEquals("android.content.pm.action.REQUEST_PERMISSIONS",permissionUi.getAction());
            assertNoLaunch();
            shadowOf(app).grantPermissions(mic,notifications);
            shadowOf(a.getSystemService(NotificationManager.class)).setNotificationsEnabled(true);
            a.onRequestPermissionsResult(request.requestCode,request.requestedPermissions,
                    new int[]{PackageManager.PERMISSION_GRANTED,PackageManager.PERMISSION_GRANTED});
            shadowOf(android.os.Looper.getMainLooper()).idle();
            assertNoLaunch();
            noExperiments(a);
            assertTrue(visible(a).stream().anyMatch(t->t.getText().toString().contains("开始 GPT-Live 1.1")));
            render(a.getWindow().getDecorView(),"screen-ready");
            assertFalse(app.getSharedPreferences("local",0).contains("route"));
            assertEquals("placeholder",vault.getString("encrypted",null));
            assertNoLaunch();
        }
    }

    private MediaSession session(DriveService d) throws Exception {
        var field=DriveService.class.getDeclaredField("session");
        field.setAccessible(true);
        return (MediaSession)field.get(d);
    }

    // Dispatch through Android's session callback so getCurrentControllerInfo()
    // is populated for both media items and the player custom actions.
    private void controller(DriveService d,int uid,String command,String argument) throws Exception {
        var cb=Class.forName("android.media.session.MediaSession$CallbackMessageHandler");
        var msg=cb.getDeclaredField("MSG_"+command);
        msg.setAccessible(true);
        var call=MediaSession.class.getDeclaredMethod("postToCallback",RemoteUserInfo.class,int.class,Object.class,Bundle.class);
        call.setAccessible(true);
        call.invoke(session(d),new RemoteUserInfo(HOST,321,uid),msg.getInt(null),argument,null);
        shadowOf(android.os.Looper.getMainLooper()).idle();
    }

    @Implements(MediaBrowserService.Result.class)
    public static class ResultShadow {
        static Object saved;
        @Implementation protected void sendResult(Object result){ saved=result; }
    }
    @SuppressWarnings("unchecked")
    private List<MediaItem> rows(DriveService d,String id) throws Exception {
        var c=MediaBrowserService.Result.class.getDeclaredConstructor(MediaBrowserService.class,Object.class);
        c.setAccessible(true);
        ResultShadow.saved=null;
        d.onLoadChildren(id,c.newInstance(d,id));
        assertNotNull("sendResult called for "+id,ResultShadow.saved);
        return (List<MediaItem>)ResultShadow.saved;
    }
    private int installAuto(DriveService d) throws Exception {
        PackageInfo pkg=new PackageInfo();
        pkg.packageName=HOST;
        pkg.applicationInfo=new ApplicationInfo();
        pkg.applicationInfo.packageName=HOST;
        pkg.applicationInfo.uid=16071;
        shadowOf(d.getPackageManager()).installPackage(pkg);
        return d.getPackageManager().getPackageUid(HOST,0);
    }
    private void checkItem(MediaItem item,String id,String title) {
        assertTrue(item.isPlayable());
        assertEquals(id,item.getMediaId());
        var desc=item.getDescription();
        assertEquals(title,desc.getTitle().toString());
        assertNotNull(desc.getIconBitmap());
        assertFalse(desc.getIconBitmap().sameAs(Bitmap.createBitmap(128,128,Bitmap.Config.ARGB_8888)));
        System.out.println("Menu: "+desc.getTitle()+" / "+desc.getSubtitle());
    }

    private String hint(DriveService d,String tab) throws Exception {
        return rows(d,tab).get(0).getDescription().getSubtitle().toString();
    }

    @Test public void service() throws Exception {
        var handle=Robolectric.buildService(DriveService.class).create();
        DriveService d=handle.get();
        try {
            assertNotNull(d.getSessionToken());
            assertEquals(APP,d.getPackageName());
            assertEquals("一路聊",d.getApplicationInfo().loadLabel(d.getPackageManager()).toString());
            int uid=installAuto(d);
            assertNull(d.onGetRoot("other",uid,null));
            assertNull(d.onGetRoot(HOST,uid+1,null));
            var root=d.onGetRoot(HOST,uid,null);
            assertNotNull(root);
            for(String key:new String[]{MediaBrowserService.BrowserRoot.EXTRA_RECENT,MediaBrowserService.BrowserRoot.EXTRA_SUGGESTED}){
                var h=new Bundle();h.putBoolean(key,true);
                var r=d.onGetRoot(HOST,uid,h);
                assertTrue(rows(d,r.getRootId()).isEmpty());
            }
            var tabs=rows(d,root.getRootId());
            assertEquals(1,tabs.size());
            assertTrue(tabs.get(0).isBrowsable());
            String tab=tabs.get(0).getMediaId();
            var api=rows(d,tab);
            assertEquals(2,api.size());
            checkItem(api.get(0),"api/start","开始 GPT-Live 1.1");
            checkItem(api.get(1),"api/stop","结束 GPT-Live 1.1");
            String setup=hint(d,tab);
            assertTrue(setup.contains("配置 API"));
            controller(d,uid,"PLAY_MEDIA_ID","live/voice");
            controller(d,uid,"CUSTOM_ACTION","VOICE_TAP");
            controller(d,uid+1,"CUSTOM_ACTION","API_START");
            controller(d,uid,"PLAY",null);
            controller(d,uid,"PLAY_MEDIA_ID","state/api");
            controller(d,uid,"PLAY_MEDIA_ID","api/stop");
            assertEquals(setup,hint(d,tab));
            controller(d,uid,"PLAY_MEDIA_ID","api/start");
            assertEquals(setup,hint(d,tab));
            assertFalse(session(d).isActive());
            assertNoLaunch();
        } finally {handle.destroy();}
    }

    @Test public void lockedCarAndUnconfiguredApi() throws Exception {
        var handle=Robolectric.buildService(DriveService.class).create();
        DriveService d=handle.get();
        var keyguard=shadowOf(d.getSystemService(KeyguardManager.class));
        var power=shadowOf(d.getSystemService(android.os.PowerManager.class));
        try {
            keyguard.setIsDeviceLocked(true);
            power.setIsInteractive(false);
            int uid=installAuto(d);
            String root=d.onGetRoot(HOST,uid,null).getRootId();
            String tab=rows(d,root).get(0).getMediaId();
            controller(d,uid,"CUSTOM_ACTION","VOICE_TAP");
            assertTrue(hint(d,tab).contains("配置 API"));
            assertFalse(session(d).isActive());
            assertNoLaunch();
            controller(d,uid,"CUSTOM_ACTION","API_START");
            assertTrue(hint(d,tab).contains("配置 API"));
            controller(d,uid,"CUSTOM_ACTION","API_STOP");
            assertFalse(session(d).isActive());
            assertNoLaunch();
        } finally {
            keyguard.setIsDeviceLocked(false);
            power.setIsInteractive(true);
            handle.destroy();
        }
    }

    @Test public void upgradeFromApiAndCancelFromPhone() throws Exception {
        var app=RuntimeEnvironment.getApplication();
        var prefs=app.getSharedPreferences("local",0);
        prefs.edit().putInt("route",6).putBoolean("two_modes",true).apply();
        var vault=app.getSharedPreferences("api_private",0);
        vault.edit().putString("encrypted","placeholder").apply();
        shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO,
                android.Manifest.permission.POST_NOTIFICATIONS);
        shadowOf(app.getSystemService(NotificationManager.class)).setNotificationsEnabled(true);
        var handle=Robolectric.buildService(DriveService.class).create();
        DriveService d=handle.get();
        var clazz=Class.forName(APP+".MainActivity").asSubclass(Activity.class);
        try(var ctrl=Robolectric.buildActivity(clazz)) {
            assertFalse(prefs.contains("route"));
            assertFalse(prefs.contains("two_modes"));
            assertEquals("placeholder",vault.getString("encrypted",null));
            int uid=installAuto(d);
            String root=d.onGetRoot(HOST,uid,null).getRootId();
            String tab=rows(d,root).get(0).getMediaId();
            ctrl.setup();
            Activity a=ctrl.get();
            expect(a,"管理 API 密钥");
            noExperiments(a);
            controller(d,uid,"PLAY",null);
            controller(d,uid,"PLAY_MEDIA_ID","live/voice");
            controller(d,uid,"CUSTOM_ACTION","VOICE_TAP");
            controller(d,uid+1,"PLAY_MEDIA_ID","api/start");
            assertNoLaunch();
            controller(d,uid,"PLAY_MEDIA_ID","api/start");
            // Robolectric records the service Intent only. No service or network is run.
            assertNotNull(shadowOf(app).getNextStartedService());
            assertTrue(session(d).isActive());
            assertEquals("state/api",rows(d,tab).get(0).getMediaId());
            expect(a,"取消连接");
            tap(a,"取消连接");
            assertFalse(session(d).isActive());
            assertEquals("api/start",rows(d,tab).get(0).getMediaId());
            assertEquals("placeholder",vault.getString("encrypted",null));
            assertNoLaunch();
        } finally {handle.destroy();}
    }
}
