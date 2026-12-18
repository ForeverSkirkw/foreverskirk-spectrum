package com.foreverskirk.spectrum;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;

public class MainActivity extends Activity {
    private WebView webView;
    private ValueCallback<Uri[]> fileCallback;
    private static final int FILE_REQ = 1001;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        webView = new WebView(this);
        setContentView(webView);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(false);
        webView.setLayerType(WebView.LAYER_TYPE_HARDWARE, null);

        webView.addJavascriptInterface(new Bridge(), "AndroidBridge");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                // Intercept blob:/data: download clicks and hand them to native saving.
                view.evaluateJavascript(
                    "(function(){if(window.__dlHook)return;window.__dlHook=1;" +
                    "document.addEventListener('click',function(e){var a=e.target.closest&&e.target.closest('a[download]');" +
                    "if(!a)return;var href=a.href||'';var name=a.download||'download';" +
                    "if(href.indexOf('blob:')===0||href.indexOf('data:')===0){e.preventDefault();" +
                    "fetch(href).then(function(r){return r.blob()}).then(function(b){var fr=new FileReader();" +
                    "fr.onload=function(){var s=String(fr.result);var i=s.indexOf(',');" +
                    "AndroidBridge.saveBase64(name,b.type||'application/octet-stream',s.substring(i+1))};" +
                    "fr.readAsDataURL(b)}).catch(function(err){AndroidBridge.toast('下載失敗:'+err)})}},true)})()",
                    null);
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                Intent intent = params.createIntent();
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                try {
                    startActivityForResult(Intent.createChooser(intent, "選擇檔案"), FILE_REQ);
                } catch (Exception e) {
                    fileCallback = null;
                    Toast.makeText(MainActivity.this, "找不到檔案選擇器", Toast.LENGTH_SHORT).show();
                    return false;
                }
                return true;
            }
        });

        webView.setDownloadListener((url, userAgent, contentDisposition, mimeType, contentLength) -> {
            try {
                if (url.startsWith("blob:") || url.startsWith("data:")) {
                    webView.evaluateJavascript(
                        "fetch(" + org.json.JSONObject.quote(url) + ").then(r=>r.blob()).then(b=>{var fr=new FileReader();" +
                        "fr.onload=function(){var s=String(fr.result);AndroidBridge.saveBase64('spectrum-export'," +
                        "b.type||'application/octet-stream',s.substring(s.indexOf(',')+1))};fr.readAsDataURL(b)})",
                        null);
                } else {
                    DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
                    req.setMimeType(mimeType);
                    req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "spectrum-download");
                    ((DownloadManager) getSystemService(DOWNLOAD_SERVICE)).enqueue(req);
                    Toast.makeText(this, "開始下載到 Downloads", Toast.LENGTH_SHORT).show();
                }
            } catch (Exception e) {
                Toast.makeText(this, "下載失敗: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        });

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        } else {
            try {
                InputStream in = getAssets().open("index.html.gz.b64");
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192]; int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                in.close();
                byte[] gz = Base64.decode(bos.toString(StandardCharsets.UTF_8.name()).trim(), Base64.DEFAULT);
                GZIPInputStream gis = new GZIPInputStream(new ByteArrayInputStream(gz));
                ByteArrayOutputStream out2 = new ByteArrayOutputStream();
                while ((n = gis.read(buf)) > 0) out2.write(buf, 0, n);
                String html = out2.toString(StandardCharsets.UTF_8.name());
                webView.loadDataWithBaseURL("file:///android_asset/", html, "text/html", "UTF-8", null);
            } catch (Exception e) {
                Toast.makeText(this, "載入失敗: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        }
    }

    public class Bridge {
        @JavascriptInterface
        public void toast(String msg) {
            runOnUiThread(() -> Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show());
        }

        @JavascriptInterface
        public void saveBase64(String name, String mime, String b64) {
            try {
                byte[] data = Base64.decode(b64, Base64.DEFAULT);
                String safe = (name == null || name.trim().isEmpty()) ? "spectrum-export" : name.trim();
                if (!safe.contains(".")) {
                    if (mime != null && mime.contains("mp4")) safe += ".mp4";
                    else if (mime != null && mime.contains("webm")) safe += ".webm";
                    else if (mime != null && mime.contains("html")) safe += ".html";
                }
                ContentValues values = new ContentValues();
                values.put(MediaStore.Downloads.DISPLAY_NAME, safe);
                values.put(MediaStore.Downloads.MIME_TYPE, mime);
                values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri == null) throw new Exception("無法建立檔案");
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    out.write(data);
                }
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "已存到 Downloads/" + safe, Toast.LENGTH_LONG).show());
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "儲存失敗: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_REQ && fileCallback != null) {
            Uri[] result = null;
            if (resultCode == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int n = data.getClipData().getItemCount();
                    result = new Uri[n];
                    for (int i = 0; i < n; i++) result[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    result = new Uri[]{data.getData()};
                }
            }
            fileCallback.onReceiveValue(result);
            fileCallback = null;
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        webView.saveState(outState);
    }

    @Override
    public void onBackPressed() {
        if (webView.canGoBack()) webView.goBack();
        else super.onBackPressed();
    }
}
