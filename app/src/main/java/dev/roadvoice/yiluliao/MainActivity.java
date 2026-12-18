package dev.roadvoice.yiluliao;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import static android.view.ViewGroup.LayoutParams.*;

public final class MainActivity extends Activity {
    private static final int INK=0xff0c151b, PANEL=0xff17262e, WHITE=0xfff0f6f7,
            SUB=0xffaec1c9, MINT=0xff6be7c7;
    private static final int AUDIO = 72, CORAL=0xffffa798;
    private static final java.util.concurrent.ExecutorService vault =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private TextView state, hint, primary, setting, detail;
    private Chronometer timer;
    private boolean busy;
    private final SharedPreferences.OnSharedPreferenceChangeListener listener = (s,key) -> refresh();

    @Override protected void onResume() {
        super.onResume();
        Voice.prefs(this).registerOnSharedPreferenceChangeListener(listener);
        refresh();
    }
    @Override protected void onPause() {
        Voice.prefs(this).unregisterOnSharedPreferenceChangeListener(listener);
        timer.stop();
        super.onPause();
    }

    private int dp(int n) {return Math.round(n * getResources().getDisplayMetrics().density);}
    private GradientDrawable bg(int color, int radius) {
        GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius)); return d;
    }
    private LinearLayout box(boolean row) {
        LinearLayout s = new LinearLayout(this);
        s.setOrientation(row ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        if(row) s.setGravity(Gravity.CENTER_VERTICAL);
        return s;
    }
    private void pad(View v,int h,int vpad){v.setPadding(dp(h),dp(vpad),dp(h),dp(vpad));}
    private void add(LinearLayout p, View v, int gap) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        lp.topMargin=dp(gap); p.addView(v,lp);
    }
    private TextView label(String t, int size, int color, boolean bold) {
        TextView v=new TextView(this); v.setText(t); v.setTextSize(size);
        v.setTextColor(color); v.setIncludeFontPadding(false);
        v.setLineSpacing(dp(2),1f);
        if(bold) v.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return v;
    }
    private void tappable(View v,int color,int rad,View.OnClickListener click){
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x285e8a92),bg(color,rad),null));
        v.setOnClickListener(click);
        v.setFocusable(true);
        v.setMinimumHeight(dp(48));
    }
    private TextView button(String title, int size) {
        TextView t=label(title,size,WHITE,true);
        t.setGravity(Gravity.CENTER);
        pad(t,8,12);
        t.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            @Override public void onInitializeAccessibilityNodeInfo(View v,
                    android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(v,info);
                info.setClassName(Button.class.getName());
            }
        });
        return t;
    }
    private View wave() {
        return new View(this) {
            private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
            private final int[] heights={4,8,5,12,17,7,9,15,28,10,19,34,48,22,38,56,33,15,44,31,12,25,17,9,14,18,8,11,5,8,4};
            @Override protected void onDraw(Canvas c) {
                float cy=getHeight()/2f, cx=getWidth()/2f;
                float step=Math.min(dp(9),getWidth()/33f);
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setColor(MINT);
                paint.setStrokeWidth(step*.46f);
                for (int i=0;i<heights.length;i++) {
                    float x=cx+(i-15)*step, h=dp(heights[i])/2f;
                    paint.setAlpha(255-Math.abs(i-15)*12);
                    c.drawLine(x,cy-h,x,cy+h,paint);
                }
            }
        };
    }
    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        ScrollView scroll = new ScrollView(this); scroll.setBackgroundColor(INK);
        scroll.setFillViewport(true);
        scroll.setOnApplyWindowInsetsListener((v,i) -> {
            v.setPadding(i.getSystemWindowInsetLeft(),i.getSystemWindowInsetTop(),
                    i.getSystemWindowInsetRight(),i.getSystemWindowInsetBottom()); return i;
        });
        LinearLayout screen=box(false); screen.setPadding(dp(20),dp(12),dp(20),dp(36));
        scroll.addView(screen,new ScrollView.LayoutParams(MATCH_PARENT,WRAP_CONTENT));
        LinearLayout top=box(true);
        ImageView logo=new ImageView(this); logo.setImageResource(R.drawable.wave);
        top.addView(logo,dp(31),dp(31));
        TextView title=label("一路聊",21,WHITE,true); pad(title,10,0);
        top.addView(title,new LinearLayout.LayoutParams(0,WRAP_CONTENT,1));
        TextView help=label("连接指南",15,MINT,true); help.setGravity(Gravity.CENTER);
        tappable(help,INK,14,v->guide());pad(help,6,0);top.addView(help);add(screen,top,0);

        LinearLayout deck=box(false); deck.setBackground(bg(PANEL,24)); pad(deck,20,20);
        deck.addView(wave(),MATCH_PARENT,dp(66));
        TextView platform=label("Android Auto",14,MINT,true); platform.setGravity(Gravity.CENTER);
        add(deck,platform,10);
        state=label("",23,WHITE,true); state.setGravity(Gravity.CENTER); add(deck,state,5);
        timer=new Chronometer(this); timer.setGravity(Gravity.CENTER); timer.setTextSize(21);
        timer.setTextColor(MINT); add(deck,timer,6);
        hint=label("",15,SUB,false); hint.setGravity(Gravity.CENTER); hint.setLineSpacing(dp(4),1);
        hint.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        add(deck,hint,12);
        primary=button("",17); add(deck,primary,20);
        add(screen,deck,16);

        LinearLayout pricing=box(true); pad(pricing,6,0);
        TextView price=label("活跃时每分钟 0.05 美元\n每次至少按 15 秒计费",14,SUB,false);
        pricing.addView(price,new LinearLayout.LayoutParams(0,WRAP_CONTENT,1));
        TextView fees=button("费用说明",15); fees.setTextColor(MINT);
        tappable(fees,INK,12,v->fees()); pricing.addView(fees);
        add(screen,pricing,12);

        LinearLayout row=box(true); pad(row,18,16); tappable(row,PANEL,16,v->settings());
        LinearLayout lines=box(false);
        setting=label("",16,WHITE,true); detail=label("",14,SUB,false);
        add(lines,setting,0); add(lines,detail,5);
        row.addView(lines,new LinearLayout.LayoutParams(0,WRAP_CONTENT,1));
        TextView arrow=label("›",25,SUB,false); pad(arrow,5,0);
        arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        row.addView(arrow);
        add(screen,row,12);
        TextView note=label("在车屏点开始后，语音会发送给 OpenAI。手机锁屏时，能操作车屏的人也能发起付费对话。",14,SUB,false); note.setLineSpacing(dp(4),1); pad(note,6,0); add(screen,note,16);
        setContentView(scroll);
    }

    private void primary(String title, int color, View.OnClickListener click) {
        primary.setText(title);
        primary.setTextColor(INK);
        tappable(primary,color,15,click);
        primary.setMinimumHeight(dp(56));
        primary.setEnabled(!busy);
    }
    private void refresh() {
        boolean active=ApiService.active(), connected=ApiService.connected();
        timer.stop();
        timer.setVisibility(connected ? View.VISIBLE : View.GONE);
        if (connected) { timer.setBase(ApiService.startedAt()); timer.start(); }

        boolean saved=ApiAccess.configured(this);
        setting.setText(saved ? "管理 API 密钥" : "如何获取密钥");
        detail.setText(saved ? "已在本机加密保存，可更换或移除" : "在 OpenAI 开发者平台创建项目密钥");
        state.setText("GPT-Live 1.1");
        primary.setVisibility(View.VISIBLE);
        if (active) {
            hint.setText(ApiService.status(this));
            primary(connected ? "结束对话" : "取消连接",CORAL,v->ApiService.end(this));
            primary.setEnabled(true);
        } else if (busy) {
            hint.setText("正在更新本机密钥");
            primary.setVisibility(View.GONE);
        } else if (!saved) {
            hint.setText("先配置密钥并允许麦克风和通知，\n就能从车屏发起语音对话。");
            primary("配置 API 密钥",MINT,v->credentials());
        } else if (ApiService.missing(this)!=null) {
            hint.setText("麦克风用于对话，通知可随时结束收音。\n授权不会开始对话。");
            primary("允许麦克风和通知",MINT,v->permissions());
        } else {
            String issue=ApiService.lastIssue();
            hint.setText(issue!=null ? issue : "手机已设置好。在车屏打开一路聊，\n点「开始 GPT-Live 1.1」即可对话。");
            primary.setVisibility(View.GONE);
        }
    }

    private void settings() {
        if (busy) return;
        if (ApiService.active()) {
            tip("请先结束对话再管理密钥");
            return;
        }
        if (ApiAccess.configured(this)) credentials(); else keyGuide();
    }
    private void tip(String text) { Toast.makeText(this,text,Toast.LENGTH_LONG).show(); }
    private void open(Intent i) {
        try { startActivity(i); }
        catch (RuntimeException e) { tip("无法打开，请在系统设置或浏览器中查看"); }
    }
    private String[] missingPermissions() {
        java.util.List<String> missing=new java.util.ArrayList<>();
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED)
            missing.add(android.Manifest.permission.RECORD_AUDIO);
        if (android.os.Build.VERSION.SDK_INT>=33 &&
                checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=PackageManager.PERMISSION_GRANTED)
            missing.add(android.Manifest.permission.POST_NOTIFICATIONS);
        return missing.toArray(new String[0]);
    }
    private void permissions() {
        String[] missing=missingPermissions();
        if (missing.length!=0) requestPermissions(missing,AUDIO);
        else if (ApiService.missing(this)!=null) permissionHelp();
        else refresh();
    }
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] results) {
        super.onRequestPermissionsResult(request,permissions,results);
        if (request!=AUDIO || isFinishing() || isDestroyed()) return;
        // Permission approval is never a request to record or create a paid session.
        refresh();
        if (results.length!=0 && ApiService.missing(this)!=null) permissionHelp();
    }
    private void permissionHelp() {
        new AlertDialog.Builder(this).setTitle("还需要授权")
            .setMessage("请在应用设置中允许麦克风和通知。麦克风用于语音对话，你可以从通知随时结束收音。授权不会开始计费。")
            .setPositiveButton("应用设置",(d,i)->open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:"+getPackageName()))))
            .setNegativeButton("取消",null).show();
    }

    private void fees() {
        new AlertDialog.Builder(this).setTitle("GPT-Live 1.1 费用说明")
                .setMessage("API 费用由你的 OpenAI 项目承担，和 ChatGPT 订阅分开结算。保存密钥、授权和打开菜单不会创建会话。\n\n活跃时每分钟 0.05 美元。创建会话时先计 15 秒，已包含在总时长里。对话中的停顿也可能计费，聊完请点结束。\n\n实际扣费以 OpenAI 账单为准。使用前请确认项目余额和充值设置。")
                .setPositiveButton("知道了",null)
                .setNeutralButton("查看账单",(d,i)->open(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://platform.openai.com/settings/organization/billing/overview"))))
                .show();
    }

    private void keyGuide() {
        new AlertDialog.Builder(this).setTitle("准备专用密钥")
                .setMessage("在 OpenAI 开发者平台选择可使用 GPT-Live 1.1 的项目，为一路聊单独创建密钥。使用前请检查账单和用量限制。\n\n只在自己的手机上输入密钥，不要发给他人。手机上的密钥仍有泄露风险。丢失设备时请在平台撤销密钥。")
                .setPositiveButton("打开密钥页",(d,i)->open(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://platform.openai.com/api-keys"))))
                .setNeutralButton("查看账单",(d,i)->open(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://platform.openai.com/settings/organization/billing/overview"))))
                .setNegativeButton("关闭",null).show();
    }
    private void credentials() {
        if (busy || ApiService.active()) return;
        final EditText field=new EditText(this);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING |
                android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        field.setSingleLine(true);
        field.setSaveEnabled(false);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        field.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
        field.setHint("输入专用 API 密钥");
        field.setTextSize(16);
        field.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(8192)});
        LinearLayout wrap=box(false); pad(wrap,24,8); add(wrap,field,4);
        boolean saved=ApiAccess.configured(this);
        AlertDialog.Builder b=new AlertDialog.Builder(this)
                .setTitle(saved ? "更换 API 密钥" : "配置 API 密钥")
                .setMessage("仅供个人手机使用。密钥由 Android 密钥库加密保存在本机，用于直连 OpenAI。保存时不会发起 API 请求。")
                .setView(wrap).setNegativeButton("取消",null).setPositiveButton("保存",null);
        if (saved) b.setNeutralButton("移除",(d,i)->confirmDelete());
        else b.setNeutralButton("获取帮助",(d,i)->keyGuide());
        AlertDialog dialog=b.create();
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnDismissListener(d->field.getText().clear());
        dialog.setOnShowListener(d-> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String key=field.getText().toString().trim();
            if (!ApiAccess.valid(key)) {
                field.setError("请检查项目密钥格式，不要使用管理密钥"); return;
            }
            dialog.dismiss();
            changeKey(key);
        }));
        dialog.show();
    }
    private void confirmDelete() {
        new AlertDialog.Builder(this).setTitle("移除本机密钥？")
                .setMessage("仅清除这台手机保存的密钥。如需彻底撤销，请到 OpenAI 平台操作。")
                .setNegativeButton("取消",null)
                .setPositiveButton("移除",(d,i)->changeKey(null)).show();
    }
    private void changeKey(String key) {
        if (busy || ApiService.active()) return;
        busy=true;
        refresh();
        android.content.Context c=getApplicationContext();
        vault.execute(()->{
            String result;
            try {
                if (key==null) ApiAccess.remove(c); else ApiAccess.save(c,key);
                result=key==null ? "已从本机移除" : "已加密保存，尚未联网验证";
            } catch (Exception e) { result="密钥操作失败，请检查设备安全设置"; }
            String feedback=result;
            runOnUiThread(()->{
                busy=false;
                Voice.prefs(c).edit().putLong("vault_change",android.os.SystemClock.elapsedRealtime()).apply();
                if (!isDestroyed() && !isFinishing()) { refresh(); tip(feedback); }
            });
        });
    }
    private void guide() {
        new AlertDialog.Builder(this).setTitle("连接 Android Auto")
                .setMessage("请停车后完成设置。\n\n1   在手机上配置 API 密钥，允许麦克风和通知。\n\n2   在 Android Auto 的「自定义启动器」中勾选一路聊，再连接车机。手动安装的应用可能需要在 Android Auto 开发者设置中允许「未知来源」。只在信任已安装应用时开启。\n\n3   在车屏打开一路聊，点「开始 GPT-Live 1.1」，看到「正在聆听」再开口。\n\n4   聊完点「结束 GPT-Live 1.1」、方形停止键或手机通知中的「结束对话」。单次最长 10 分钟，静默约 90 秒会自动结束。")
                .setPositiveButton("知道了",null).show();
    }
}
