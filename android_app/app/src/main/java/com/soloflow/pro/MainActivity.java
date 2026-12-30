package com.soloflow.pro;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

public class MainActivity extends AppCompatActivity {
    private static final int FILE_CHOOSER_REQ = 1001;
    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private long lastBackTs = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        webView = new WebView(this);
        setContentView(webView);

        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setDatabaseEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setAllowContentAccess(true);
        ws.setAllowFileAccessFromFileURLs(true);
        ws.setAllowUniversalAccessFromFileURLs(true);
        ws.setUseWideViewPort(true);
        ws.setLoadWithOverviewMode(true);

        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                try {
                    Intent intent = params.createIntent();
                    startActivityForResult(intent, FILE_CHOOSER_REQ);
                } catch (Exception e) {
                    filePathCallback = null;
                    Toast.makeText(MainActivity.this, "无法打开文件选择器", Toast.LENGTH_SHORT).show();
                    return false;
                }
                return true;
            }
        });

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                // Bridge Blob/DataURL downloads and window.print() cleanly to Android native APIs
                String bridgeJs =
                    "(function(){" +
                    "  if(window.__sfAndroidBridged) return; window.__sfAndroidBridged=true;" +
                    "  var origClick = HTMLAnchorElement.prototype.click;" +
                    "  HTMLAnchorElement.prototype.click = function(){" +
                    "    try {" +
                    "      if(this.download && this.href && window.AndroidBridge){" +
                    "        var fname = this.download;" +
                    "        if(this.href.indexOf('data:')===0){" +
                    "          var parts = this.href.split(',');" +
                    "          var mime = (parts[0].match(/data:([^;]+)/)||[])[1] || 'application/octet-stream';" +
                    "          window.AndroidBridge.saveBase64File(fname, parts[1]||'', mime);" +
                    "          return;" +
                    "        }" +
                    "        if(this.href.indexOf('blob:')===0){" +
                    "          fetch(this.href).then(function(r){return r.blob();}).then(function(b){" +
                    "            var fr = new FileReader();" +
                    "            fr.onloadend = function(){" +
                    "              var res = String(fr.result||'');" +
                    "              var idx = res.indexOf(',');" +
                    "              window.AndroidBridge.saveBase64File(fname, idx>=0?res.slice(idx+1):'', b.type||'application/octet-stream');" +
                    "            };" +
                    "            fr.readAsDataURL(b);" +
                    "          });" +
                    "          return;" +
                    "        }" +
                    "      }" +
                    "    } catch(e){}" +
                    "    return origClick.apply(this, arguments);" +
                    "  };" +
                    "  window.print = function(){ if(window.AndroidBridge) window.AndroidBridge.printPage(); };" +
                    "})();";
                view.evaluateJavascript(bridgeJs, null);
            }
        });

        webView.loadUrl("file:///android_asset/index.html");
    }

    public class AndroidBridge {
        @JavascriptInterface
        public void saveBase64File(String filename, String base64Data, String mimeType) {
            try {
                byte[] bytes = Base64.decode(base64Data, Base64.DEFAULT);
                String safeName = (filename == null || filename.trim().isEmpty()) ? "SoloFlow_Export.dat" : filename.replaceAll("[\\\\/:*?\"<>|]", "_");
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Downloads.DISPLAY_NAME, safeName);
                    cv.put(MediaStore.Downloads.MIME_TYPE, mimeType != null && !mimeType.isEmpty() ? mimeType : "application/octet-stream");
                    cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/SoloFlow");
                    Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    if (uri != null) {
                        try (OutputStream os = getContentResolver().openOutputStream(uri)) {
                            if (os != null) os.write(bytes);
                        }
                    }
                } else {
                    File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "SoloFlow");
                    if (!dir.exists()) dir.mkdirs();
                    try (FileOutputStream fos = new FileOutputStream(new File(dir, safeName))) {
                        fos.write(bytes);
                    }
                }
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "已保存到手机「下载/SoloFlow」：" + safeName, Toast.LENGTH_LONG).show());
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "保存失败：" + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }

        @JavascriptInterface
        public void printPage() {
            runOnUiThread(() -> {
                PrintManager pm = (PrintManager) getSystemService(Context.PRINT_SERVICE);
                if (pm != null) {
                    PrintDocumentAdapter adapter = webView.createPrintDocumentAdapter("SoloFlow_Document");
                    pm.print("SoloFlow_Pro_PDF", adapter, new PrintAttributes.Builder().build());
                }
            });
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_CHOOSER_REQ && filePathCallback != null) {
            Uri[] results = null;
            if (resultCode == Activity.RESULT_OK && data != null) {
                String dataStr = data.getDataString();
                if (dataStr != null) results = new Uri[]{Uri.parse(dataStr)};
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        }
    }

    @Override
    public void onBackPressed() {
        long now = System.currentTimeMillis();
        if (now - lastBackTs < 2000) {
            super.onBackPressed();
        } else {
            lastBackTs = now;
            Toast.makeText(this, "再按一次返回键退出 SoloFlow Pro", Toast.LENGTH_SHORT).show();
        }
    }
}
