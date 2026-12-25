package com.pdfmaster.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Insets;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.Log;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.MimeTypeMap;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

public class MainActivity extends Activity {

    private static final String TAG = "PDFMaster";
    private static final String APP_URL = "file:///android_asset/index.html";
    private static final int REQ_FILE_CHOOSER = 1001;
    private static final int REQ_STORAGE_PERMISSION = 1002;

    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Map<String, ActiveDownload> activeDownloads = new HashMap<>();

    private static class ActiveDownload {
        final String fileName;
        final String mimeType;
        Uri mediaUri;
        File legacyFile;
        OutputStream outputStream;

        ActiveDownload(String fileName, String mimeType) {
            this.fileName = fileName;
            this.mimeType = mimeType;
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        Window window = getWindow();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false);
        } else {
            window.setStatusBarColor(Color.WHITE);
            window.setNavigationBarColor(Color.WHITE);
            int flags = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            }
            window.getDecorView().setSystemUiVisibility(flags);
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.WHITE);

        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    int mask = WindowInsets.Type.systemBars()
                            | WindowInsets.Type.displayCutout()
                            | WindowInsets.Type.ime();
                    Insets sys = insets.getInsets(mask);
                    v.setPadding(sys.left, sys.top, sys.right, sys.bottom);
                    return WindowInsets.CONSUMED;
                } else {
                    v.setPadding(
                            insets.getSystemWindowInsetLeft(),
                            insets.getSystemWindowInsetTop(),
                            insets.getSystemWindowInsetRight(),
                            insets.getSystemWindowInsetBottom()
                    );
                    return insets.consumeSystemWindowInsets();
                }
            }
        });

        webView = new WebView(this);
        webView.setBackgroundColor(Color.WHITE);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
        );
        root.addView(webView, params);
        setContentView(root);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) {
                int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                controller.setSystemBarsAppearance(mask, mask);
            }
        }

        configureWebView();

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        } else {
            webView.loadUrl(APP_URL);
        }
    }

    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"})
    private void configureWebView() {
        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        s.setTextZoom(100);

        String ua = s.getUserAgentString();
        if (ua != null) {
            ua = ua.replace("; wv", "").replaceAll("Version/\\d+\\.\\d+\\s*", "");
            s.setUserAgentString(ua);
        }

        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);

        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (request == null || request.getUrl() == null) return false;
                Uri uri = request.getUrl();
                String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
                if ("file".equals(scheme) || "blob".equals(scheme) || "data".equals(scheme) || "about".equals(scheme)) {
                    return false;
                }
                if (request.isForMainFrame() && ("http".equals(scheme) || "https".equals(scheme))) {
                    openExternalUri(uri);
                    return true;
                }
                if ("mailto".equals(scheme) || "tel".equals(scheme)) {
                    openExternalUri(uri);
                    return true;
                }
                return false;
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                WebView tempView = new WebView(MainActivity.this);
                tempView.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                        if (req != null && req.getUrl() != null) {
                            openExternalUri(req.getUrl());
                        }
                        v.destroy();
                        return true;
                    }
                });
                WebView.WebViewTransport transport = (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(tempView);
                resultMsg.sendToTarget();
                return true;
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage cm) {
                if (cm != null && cm.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                    Log.e(TAG, "JS Error: " + cm.message() + " (" + cm.sourceId() + ":" + cm.lineNumber() + ")");
                }
                return super.onConsoleMessage(cm);
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;

                boolean allowMultiple = params != null
                        && params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE;

                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, allowMultiple);

                // Only restrict to image/* when the tool strictly accepts images.
                // Using */* for PDFs/Office docs avoids OEM file managers graying out valid files.
                String[] accept = params != null ? params.getAcceptTypes() : null;
                if (isImageOnlyAccept(accept)) {
                    intent.setType("image/*");
                } else {
                    intent.setType("*/*");
                }

                try {
                    startActivityForResult(Intent.createChooser(intent, "Select file(s)"), REQ_FILE_CHOOSER);
                    return true;
                } catch (ActivityNotFoundException e) {
                    filePathCallback = null;
                    Toast.makeText(MainActivity.this, "No file picker app available.", Toast.LENGTH_SHORT).show();
                    return false;
                }
            }
        });

        webView.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition,
                                        String mimetype, long contentLength) {
                if (url == null) return;
                if (url.startsWith("blob:") || url.startsWith("data:")) {
                    String guess = URLUtil.guessFileName(url, contentDisposition, mimetype);
                    String js = "(function(){var u=" + quoteJs(url) + ",n=" + quoteJs(guess) + ";" +
                            "var b=window.__pdfmasterBlobMap&&window.__pdfmasterBlobMap.get(u);" +
                            "if(b&&window.__pdfmasterSaveBlob){window.__pdfmasterSaveBlob(b,n);return;}" +
                            "fetch(u).then(function(r){return r.blob();}).then(function(bl){" +
                            "if(window.__pdfmasterSaveBlob)window.__pdfmasterSaveBlob(bl,n);});})();";
                    webView.evaluateJavascript(js, null);
                    return;
                }
                try {
                    DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
                    String fileName = sanitizeFileName(URLUtil.guessFileName(url, contentDisposition, mimetype));
                    req.setMimeType(mimetype);
                    req.setTitle(fileName);
                    req.setDescription("Downloading with PDFMaster...");
                    req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
                    DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                    if (dm != null) {
                        dm.enqueue(req);
                        Toast.makeText(MainActivity.this, "Downloading " + fileName, Toast.LENGTH_SHORT).show();
                    }
                } catch (Exception e) {
                    openExternalUri(Uri.parse(url));
                }
            }
        });
    }

    private boolean isImageOnlyAccept(String[] acceptTypes) {
        if (acceptTypes == null || acceptTypes.length == 0) return false;
        boolean foundAny = false;
        for (String raw : acceptTypes) {
            if (raw == null) continue;
            for (String token : raw.split(",")) {
                String t = token.trim().toLowerCase(Locale.ROOT);
                if (t.isEmpty()) continue;
                foundAny = true;
                if (!(t.startsWith("image/") || ".jpg".equals(t) || ".jpeg".equals(t)
                        || ".png".equals(t) || ".webp".equals(t) || ".gif".equals(t) || ".bmp".equals(t))) {
                    return false;
                }
            }
        }
        return foundAny;
    }

    private void openExternalUri(Uri uri) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, uri);
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Cannot open link.", Toast.LENGTH_SHORT).show();
        }
    }

    private static String quoteJs(String s) {
        if (s == null) return "''";
        return "'" + s.replace("\\", "\\\\")
                .replace("'", "\\'")
                .replace("\n", "\\n")
                .replace("\r", "\\r") + "'";
    }

    private static String sanitizeFileName(String raw) {
        String name = raw == null ? "" : raw.trim();
        name = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]+", "_");
        while (name.contains("..")) name = name.replace("..", "_");
        if (name.isEmpty() || ".".equals(name)) {
            name = "pdfmaster-output.pdf";
        }
        return name;
    }

    private static String guessMimeFromName(String fileName, String fallback) {
        String ext = "";
        int dot = fileName.lastIndexOf('.');
        if (dot >= 0 && dot < fileName.length() - 1) {
            ext = fileName.substring(dot + 1).toLowerCase(Locale.ROOT);
        }
        if (!ext.isEmpty()) {
            String mapped = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            if (mapped != null && !mapped.isEmpty()) return mapped;
            switch (ext) {
                case "pdf": return "application/pdf";
                case "zip": return "application/zip";
                case "jpg":
                case "jpeg": return "image/jpeg";
                case "png": return "image/png";
                case "webp": return "image/webp";
                case "txt": return "text/plain";
                case "csv": return "text/csv";
                case "html": return "text/html";
                case "json": return "application/json";
                case "docx": return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
                case "xlsx": return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
                case "pptx": return "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            }
        }
        return (fallback != null && !fallback.isEmpty()) ? fallback : "application/octet-stream";
    }

    private boolean ensureLegacyStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return true;
        if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED) {
            return true;
        }
        mainHandler.post(() -> {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_STORAGE_PERMISSION);
            Toast.makeText(MainActivity.this, "Please allow storage access, then tap Download again.", Toast.LENGTH_LONG).show();
        });
        return false;
    }

    private class AndroidBridge {
        @JavascriptInterface
        public void showToast(final String message) {
            if (message == null || message.trim().isEmpty()) return;
            mainHandler.post(() -> Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show());
        }

        @JavascriptInterface
        public String startDownload(String rawFileName, String rawMimeType) {
            String fileName = sanitizeFileName(rawFileName);
            String mimeType = guessMimeFromName(fileName, rawMimeType);

            if (!ensureLegacyStoragePermission()) {
                return "";
            }

            ActiveDownload dl = new ActiveDownload(fileName, mimeType);
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
                    values.put(MediaStore.Downloads.MIME_TYPE, mimeType);
                    values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                    values.put(MediaStore.Downloads.IS_PENDING, 1);

                    ContentResolver resolver = getContentResolver();
                    Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                    if (uri == null) {
                        throw new IOException("Unable to create file in Downloads.");
                    }
                    dl.mediaUri = uri;
                    dl.outputStream = resolver.openOutputStream(uri);
                    if (dl.outputStream == null) {
                        throw new IOException("Unable to open output stream.");
                    }
                } else {
                    File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                    if (!dir.exists()) dir.mkdirs();
                    File out = uniqueFile(dir, fileName);
                    dl.legacyFile = out;
                    dl.outputStream = new FileOutputStream(out);
                }

                String id = UUID.randomUUID().toString();
                synchronized (activeDownloads) {
                    activeDownloads.put(id, dl);
                }
                return id;
            } catch (Exception e) {
                Log.e(TAG, "startDownload failed", e);
                cleanupDownload(dl, true);
                final String msg = e.getMessage() != null ? e.getMessage() : "Storage error";
                mainHandler.post(() -> Toast.makeText(MainActivity.this, "Save failed: " + msg, Toast.LENGTH_LONG).show());
                return "";
            }
        }

        @JavascriptInterface
        public boolean writeDownloadChunk(String id, String base64Chunk) {
            ActiveDownload dl;
            synchronized (activeDownloads) {
                dl = activeDownloads.get(id);
            }
            if (dl == null || dl.outputStream == null) return false;
            try {
                byte[] bytes = Base64.decode(base64Chunk, Base64.DEFAULT);
                dl.outputStream.write(bytes);
                return true;
            } catch (Exception e) {
                Log.e(TAG, "writeDownloadChunk failed", e);
                return false;
            }
        }

        @JavascriptInterface
        public void finishDownload(String id) {
            ActiveDownload dl;
            synchronized (activeDownloads) {
                dl = activeDownloads.remove(id);
            }
            if (dl == null) return;
            try {
                if (dl.outputStream != null) {
                    dl.outputStream.flush();
                    dl.outputStream.close();
                    dl.outputStream = null;
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && dl.mediaUri != null) {
                    ContentValues values = new ContentValues();
                    values.put(MediaStore.Downloads.IS_PENDING, 0);
                    getContentResolver().update(dl.mediaUri, values, null, null);
                    final Uri savedUri = dl.mediaUri;
                    final String savedName = dl.fileName;
                    final String savedMime = dl.mimeType;
                    mainHandler.post(() -> onSavedSuccess(savedName, savedMime, savedUri));
                } else if (dl.legacyFile != null) {
                    final File f = dl.legacyFile;
                    MediaScannerConnection.scanFile(
                            MainActivity.this,
                            new String[]{f.getAbsolutePath()},
                            new String[]{dl.mimeType},
                            null
                    );
                    mainHandler.post(() -> Toast.makeText(
                            MainActivity.this,
                            "Saved to Downloads/" + f.getName(),
                            Toast.LENGTH_LONG
                    ).show());
                }
            } catch (Exception e) {
                Log.e(TAG, "finishDownload failed", e);
                cleanupDownload(dl, true);
                final String msg = e.getMessage() != null ? e.getMessage() : "Error finishing download";
                mainHandler.post(() -> Toast.makeText(MainActivity.this, "Save failed: " + msg, Toast.LENGTH_LONG).show());
            }
        }

        @JavascriptInterface
        public void cancelDownload(String id) {
            ActiveDownload dl;
            synchronized (activeDownloads) {
                dl = activeDownloads.remove(id);
            }
            if (dl != null) {
                cleanupDownload(dl, true);
            }
        }
    }

    private void onSavedSuccess(String fileName, String mimeType, Uri uri) {
        if (isFinishing() || isDestroyed()) {
            Toast.makeText(this, "Saved to Downloads: " + fileName, Toast.LENGTH_LONG).show();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("File Saved")
                .setMessage(fileName + " has been saved to your Downloads folder.")
                .setPositiveButton("Open", (d, w) -> {
                    Intent view = new Intent(Intent.ACTION_VIEW);
                    view.setDataAndType(uri, mimeType);
                    view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    try {
                        startActivity(view);
                    } catch (ActivityNotFoundException e) {
                        Toast.makeText(this, "No app found to open this file type.", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNeutralButton("Share", (d, w) -> {
                    Intent share = new Intent(Intent.ACTION_SEND);
                    share.setType(mimeType);
                    share.putExtra(Intent.EXTRA_STREAM, uri);
                    share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    try {
                        startActivity(Intent.createChooser(share, "Share " + fileName));
                    } catch (ActivityNotFoundException e) {
                        Toast.makeText(this, "No app available to share.", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private File uniqueFile(File dir, String fileName) {
        File candidate = new File(dir, fileName);
        if (!candidate.exists()) return candidate;
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        String ext = dot > 0 ? fileName.substring(dot) : "";
        for (int i = 1; i < 1000; i++) {
            candidate = new File(dir, base + " (" + i + ")" + ext);
            if (!candidate.exists()) return candidate;
        }
        return new File(dir, base + "-" + System.currentTimeMillis() + ext);
    }

    private void cleanupDownload(ActiveDownload dl, boolean deletePartial) {
        try {
            if (dl.outputStream != null) {
                dl.outputStream.close();
                dl.outputStream = null;
            }
        } catch (IOException ignored) {}
        if (deletePartial) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && dl.mediaUri != null) {
                try {
                    getContentResolver().delete(dl.mediaUri, null, null);
                } catch (Exception ignored) {}
            } else if (dl.legacyFile != null && dl.legacyFile.exists()) {
                dl.legacyFile.delete();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_FILE_CHOOSER) return;
        if (filePathCallback == null) return;

        Uri[] results = null;
        if (resultCode == Activity.RESULT_OK && data != null) {
            List<Uri> uris = new ArrayList<>();
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) {
                    Uri u = clip.getItemAt(i).getUri();
                    if (u != null) uris.add(u);
                }
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            if (!uris.isEmpty()) {
                results = uris.toArray(new Uri[0]);
            }
        }

        filePathCallback.onReceiveValue(results);
        filePathCallback = null;
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) {
            webView.saveState(outState);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
    }

    @Override
    protected void onPause() {
        CookieManager.getInstance().flush();
        if (webView != null) webView.onPause();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        synchronized (activeDownloads) {
            for (ActiveDownload dl : activeDownloads.values()) {
                cleanupDownload(dl, true);
            }
            activeDownloads.clear();
        }
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }
}
