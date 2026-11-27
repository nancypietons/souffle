package fr.nancypietons.souffle;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.media.AudioManager;
import android.os.Bundle;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

public class MainActivity extends Activity {
    WebView web;
    Bridge bridge;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Color.parseColor("#2F5D8A"));
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        Detector.ensureChannel(this);
        if (Detector.prefs(this).getBoolean("enabled", false) && !Detector.isScheduled(this)) {
            Detector.schedule(this);
        }

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        web.setWebViewClient(new WebViewClient());
        bridge = new Bridge(this);
        web.addJavascriptInterface(bridge, "Android");
        setContentView(web);

        readIntent(getIntent());
        web.loadUrl("file:///android_asset/index.html");
    }

    private void readIntent(Intent i) {
        if (i == null) return;
        String tech = i.getStringExtra("tech");
        if (tech != null) {
            bridge.pendingTech = tech;
            bridge.pendingAlert = i.getStringExtra("alert");
            i.removeExtra("tech");
            i.removeExtra("alert");
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        readIntent(intent);
        resumeJs();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumeJs();
    }

    void resumeJs() {
        if (web != null) web.evaluateJavascript("window.souffleResume&&window.souffleResume()", null);
    }

    @Override
    protected void onDestroy() {
        if (bridge != null) bridge.shutdown();
        super.onDestroy();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        resumeJs();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        web.evaluateJavascript("window.souffleBack?window.souffleBack():false", value -> {
            if (!"true".equals(value)) MainActivity.super.onBackPressed();
        });
    }
}
