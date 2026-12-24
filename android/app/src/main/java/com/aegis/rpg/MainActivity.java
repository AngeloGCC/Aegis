package com.aegis.rpg;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.HapticFeedbackConstants;
import android.view.Window;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.webkit.WebViewAssetLoader;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public class MainActivity extends AppCompatActivity {

    private static WeakReference<MainActivity> activeInstance = new WeakReference<>(null);
    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private String pendingBackupContent;
    private File pendingUpdateApk;
    private String pendingOpenTab;
    private boolean pageLoaded = false;
    private long lastBackPressMs = 0L;

    private final ActivityResultLauncher<String> notifPermLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                // Permissão tratada nativamente
            });

    private final ActivityResultLauncher<Intent> fileChooserLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (filePathCallback == null) return;
                Uri[] results = null;
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                    Uri dataUri = result.getData().getData();
                    if (dataUri != null) {
                        results = new Uri[]{dataUri};
                    }
                }
                filePathCallback.onReceiveValue(results);
                filePathCallback = null;
            });

    private final ActivityResultLauncher<Intent> saveBackupLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null && pendingBackupContent != null) {
                    Uri uri = result.getData().getData();
                    if (uri != null) {
                        try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                            if (out != null) {
                                out.write(pendingBackupContent.getBytes(StandardCharsets.UTF_8));
                                out.flush();
                                runOnUiThread(() -> webView.evaluateJavascript(
                                        "if (typeof showToast === 'function') showToast('⬇️ Backup JSON salvo com sucesso!', 'sky');",
                                        null
                                ));
                            }
                        } catch (Exception e) {
                            Toast.makeText(this, "Erro ao salvar backup: " + e.getMessage(), Toast.LENGTH_LONG).show();
                        }
                    }
                }
                pendingBackupContent = null;
            });

    private final ActivityResultLauncher<Intent> unknownSourcesLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (pendingUpdateApk != null && pendingUpdateApk.exists()) {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || getPackageManager().canRequestPackageInstalls()) {
                        launchApkInstaller(pendingUpdateApk);
                    } else {
                        notifyUpdateProgress(0, "Permissão necessária para instalar atualização.", false, "permission");
                    }
                }
            });

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        activeInstance = new WeakReference<>(this);

        // Barra de status e navegação nativas combinando com o tema escuro do AEGIS
        Window win = getWindow();
        win.setStatusBarColor(Color.parseColor("#020617"));
        win.setNavigationBarColor(Color.parseColor("#050C1D"));
        WindowInsetsControllerCompat insetsCtrl = WindowCompat.getInsetsController(win, win.getDecorView());
        if (insetsCtrl != null) {
            insetsCtrl.setAppearanceLightStatusBars(false);
            insetsCtrl.setAppearanceLightNavigationBars(false);
        }

        AegisReminderReceiver.ensureChannel(this);
        AegisUpdateCheckReceiver.schedule(this);
        AegisFirebaseMessagingService.initPush(this);
        requestNotifPermissionIfNeeded();
        pendingOpenTab = getIntent() != null ? getIntent().getStringExtra("open_tab") : null;

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#020617"));
        webView.setHapticFeedbackEnabled(true);
        setContentView(webView);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(true);
        settings.setBuiltInZoomControls(false);
        settings.setDisplayZoomControls(false);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setMediaPlaybackRequiresUserGesture(false);

        final WebViewAssetLoader assetLoader = new WebViewAssetLoader.Builder()
                .addPathHandler("/assets/", new WebViewAssetLoader.AssetsPathHandler(this))
                .build();

        webView.setWebViewClient(new WebViewClient() {
            @Nullable
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri reqUri = request.getUrl();
                if (reqUri != null
                        && "appassets.androidplatform.net".equals(reqUri.getHost())
                        && "/assets/index.html".equals(reqUri.getPath())) {
                    File otaHtml = AegisOtaManager.resolveActiveOtaHtml(MainActivity.this);
                    if (otaHtml != null && otaHtml.exists()) {
                        try {
                            return new WebResourceResponse("text/html", "UTF-8", new FileInputStream(otaHtml));
                        } catch (Exception ignored) {
                        }
                    }
                }
                return assetLoader.shouldInterceptRequest(reqUri);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                pageLoaded = true;
                deliverPendingTab();
                deliverPendingWidgetToggles();
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String host = uri.getHost();
                if ("appassets.androidplatform.net".equals(host)) {
                    return false;
                }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (Exception ignored) {
                }
                return true;
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(
                    WebView webView,
                    ValueCallback<Uri[]> callback,
                    FileChooserParams fileChooserParams
            ) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                boolean wantsImage = false;
                if (fileChooserParams != null && fileChooserParams.getAcceptTypes() != null) {
                    for (String t : fileChooserParams.getAcceptTypes()) {
                        if (t != null && t.toLowerCase().startsWith("image/")) {
                            wantsImage = true;
                            break;
                        }
                    }
                }
                if (wantsImage) {
                    intent.setType("image/*");
                } else {
                    intent.setType("*/*");
                    intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain", "image/*"});
                }
                try {
                    fileChooserLauncher.launch(intent);
                } catch (Exception e) {
                    filePathCallback = null;
                    Toast.makeText(MainActivity.this, "Não foi possível abrir o seletor de arquivos.", Toast.LENGTH_SHORT).show();
                    return false;
                }
                return true;
            }
        });

        webView.addJavascriptInterface(new AndroidBridge(), "AndroidBridge");

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                String checkJs = "(function(){" +
                        "var tv=document.getElementById('tutorial-overlay');" +
                        "if(tv && !tv.classList.contains('hidden')){ if(typeof closeTutorial==='function') closeTutorial(true); return 'closed'; }" +
                        "var ov=document.getElementById('modal-overlay');" +
                        "if(ov && !ov.classList.contains('hidden')){ if(typeof closeModal==='function') closeModal(); return 'closed'; }" +
                        "var cv=document.getElementById('confirm-overlay');" +
                        "if(cv && !cv.classList.contains('hidden')){ cv.classList.add('hidden'); cv.classList.remove('flex'); return 'closed'; }" +
                        "var ms=document.getElementById('mobile-more-sheet');" +
                        "if(ms && !ms.classList.contains('translate-y-full')){ if(typeof closeMobileMoreSheet==='function') closeMobileMoreSheet(); return 'closed'; }" +
                        "var insp=document.getElementById('inspector-panel');" +
                        "if(insp && !insp.classList.contains('translate-y-full') && window.innerWidth < 1024){ if(typeof closeInspectorMobile==='function') closeInspectorMobile(); return 'closed'; }" +
                        "return 'none';" +
                        "})()";
                webView.evaluateJavascript(checkJs, value -> {
                    if ("\"closed\"".equals(value)) {
                        return;
                    }
                    long now = System.currentTimeMillis();
                    if (now - lastBackPressMs < 2000) {
                        finish();
                    } else {
                        lastBackPressMs = now;
                        Toast.makeText(MainActivity.this, "Pressione Voltar novamente para sair", Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        } else {
            webView.loadUrl("https://appassets.androidplatform.net/assets/index.html");
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        activeInstance = new WeakReference<>(this);
        if (pageLoaded) {
            deliverPendingWidgetToggles();
        }
    }

    public static void notifyLiveWidgetToggle() {
        MainActivity act = activeInstance.get();
        if (act != null && !act.isFinishing() && act.pageLoaded) {
            act.deliverPendingWidgetToggles();
        }
    }

    public static void notifyFcmTokenReady() {
        MainActivity act = activeInstance.get();
        if (act != null && !act.isFinishing() && act.pageLoaded) {
            act.runOnUiThread(() -> {
                if (act.webView != null) {
                    act.webView.evaluateJavascript(
                            "if (typeof window.syncFcmPushToken === 'function') window.syncFcmPushToken();",
                            null
                    );
                }
            });
        }
    }

    private void deliverPendingWidgetToggles() {
        runOnUiThread(() -> {
            if (webView == null) return;
            webView.evaluateJavascript(
                    "if (typeof window.flushWidgetTogglesFromAndroid === 'function') window.flushWidgetTogglesFromAndroid();",
                    null
            );
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.hasExtra("open_tab")) {
            pendingOpenTab = intent.getStringExtra("open_tab");
            if (pageLoaded) deliverPendingTab();
        }
    }

    private void deliverPendingTab() {
        if (pendingOpenTab == null || pendingOpenTab.isEmpty()) return;
        final String tab = pendingOpenTab.replaceAll("[^a-z]", "");
        pendingOpenTab = null;
        runOnUiThread(() -> webView.evaluateJavascript(
                "if (typeof window.openTabFromAndroid === 'function') window.openTabFromAndroid('" + tab + "');",
                null
        ));
    }

    private void requestNotifPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                runOnUiThread(() -> notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS));
            }
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        webView.saveState(outState);
    }

    private void notifyUpdateProgress(int percent, String status, boolean done, @Nullable String error) {
        String safeStatus = status == null ? "" : status.replace("\\", "\\\\").replace("'", "\\'");
        String errPart = error == null ? "null" : ("'" + error.replace("\\", "\\\\").replace("'", "\\'") + "'");
        String js = "if (typeof window.onNativeUpdateProgress === 'function') window.onNativeUpdateProgress({percent:" +
                percent + ",status:'" + safeStatus + "',done:" + done + ",error:" + errPart + "});";
        runOnUiThread(() -> webView.evaluateJavascript(js, null));
    }

    private void launchApkInstaller(File apkFile) {
        runOnUiThread(() -> {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !getPackageManager().canRequestPackageInstalls()) {
                    pendingUpdateApk = apkFile;
                    Toast.makeText(this, "Autorize 'Permitir desta fonte' para atualizar o AEGIS.", Toast.LENGTH_LONG).show();
                    Intent permIntent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + getPackageName()));
                    unknownSourcesLauncher.launch(permIntent);
                    return;
                }
                Uri contentUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", apkFile);
                Intent install = new Intent(Intent.ACTION_VIEW);
                install.setDataAndType(contentUri, "application/vnd.android.package-archive");
                install.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                notifyUpdateProgress(100, "Abrindo instalador do Android...", true, null);
                startActivity(install);
                pendingUpdateApk = null;
            } catch (Exception e) {
                notifyUpdateProgress(0, "Erro ao abrir instalador: " + e.getMessage(), false, e.getMessage());
            }
        });
    }

    private class AndroidBridge {
        @JavascriptInterface
        public String getPlatform() {
            return "android";
        }

        @JavascriptInterface
        public String getAppVersion() {
            return AegisOtaManager.getInstalledApkVersion(MainActivity.this);
        }

        @JavascriptInterface
        public String getBinaryVersion() {
            return AegisOtaManager.getInstalledApkVersion(MainActivity.this);
        }

        @JavascriptInterface
        public void confirmOtaHealthy(String runningVersion) {
            AegisOtaManager.confirmOtaHealthy(MainActivity.this, runningVersion);
        }

        @JavascriptInterface
        public void applyOtaUpdate(String manifestUrl, String expectedVersion) {
            new Thread(() -> {
                AegisOtaManager.OtaResult res = AegisOtaManager.downloadAndInstallOta(
                        MainActivity.this,
                        manifestUrl,
                        expectedVersion
                );
                if (res.ok) {
                    String safeVer = res.version.replace("\\", "\\\\").replace("'", "\\'");
                    String safeNotes = (res.notes == null ? "" : res.notes).replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ");
                    String js = "if (typeof window.onOtaUpdateReady === 'function') window.onOtaUpdateReady({version:'" +
                            safeVer + "',notes:'" + safeNotes + "'});";
                    runOnUiThread(() -> webView.evaluateJavascript(js, null));
                }
            }).start();
        }

        @JavascriptInterface
        public String getDeviceLabel() {
            String mfg = Build.MANUFACTURER != null ? Build.MANUFACTURER : "Android";
            String model = Build.MODEL != null ? Build.MODEL : "";
            return (mfg + " " + model).trim();
        }

        @JavascriptInterface
        public void haptic(String kind) {
            runOnUiThread(() -> {
                int code = "confirm".equals(kind) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                        ? HapticFeedbackConstants.CONFIRM
                        : HapticFeedbackConstants.CLOCK_TICK;
                webView.performHapticFeedback(code);
            });
        }

        @JavascriptInterface
        public void updateWidgets(String jsonSnapshot) {
            if (jsonSnapshot == null) return;
            SharedPreferences prefs = getSharedPreferences(AegisStatusWidgetProvider.PREFS_NAME, MODE_PRIVATE);
            prefs.edit().putString(AegisStatusWidgetProvider.KEY_SNAPSHOT, jsonSnapshot).apply();
            AegisStatusWidgetProvider.updateAll(MainActivity.this);
            AegisCheckinWidgetProvider.updateAll(MainActivity.this);
        }

        @JavascriptInterface
        public String consumePendingWidgetToggles() {
            SharedPreferences prefs = getSharedPreferences(AegisStatusWidgetProvider.PREFS_NAME, MODE_PRIVATE);
            String pending = prefs.getString(AegisCheckinWidgetProvider.KEY_PENDING_TOGGLES, "[]");
            prefs.edit().remove(AegisCheckinWidgetProvider.KEY_PENDING_TOGGLES).apply();
            return pending != null ? pending : "[]";
        }

        @JavascriptInterface
        public String getFcmToken() {
            return AegisFirebaseMessagingService.getSavedToken(MainActivity.this);
        }

        @JavascriptInterface
        public void saveSessionBackup(String jsonPayload) {
            SharedPreferences prefs = getSharedPreferences("aegis_session_prefs", MODE_PRIVATE);
            if (jsonPayload == null || jsonPayload.isEmpty()) {
                prefs.edit().remove("session_backup_json").apply();
            } else {
                prefs.edit().putString("session_backup_json", jsonPayload).apply();
            }
        }

        @JavascriptInterface
        public String loadSessionBackup() {
            SharedPreferences prefs = getSharedPreferences("aegis_session_prefs", MODE_PRIVATE);
            return prefs.getString("session_backup_json", "");
        }

        @JavascriptInterface
        public void showNotification(String title, String body, String targetTab) {
            requestNotifPermissionIfNeeded();
            if ("update".equals(targetTab)) {
                AegisUpdateCheckReceiver.postUpdateNotification(
                        MainActivity.this,
                        title != null ? title.replaceAll("^.*v", "").replaceAll("\\s.*$", "") : "",
                        body
                );
                return;
            }
            AegisReminderReceiver.postNotification(
                    MainActivity.this,
                    (int) (System.currentTimeMillis() % 10000),
                    title != null ? title : "Aegis System",
                    body != null ? body : "",
                    targetTab
            );
        }

        @JavascriptInterface
        public void scheduleNotifications(boolean enabled, int hour, int minute) {
            if (enabled) requestNotifPermissionIfNeeded();
            AegisReminderReceiver.scheduleMorningAndNight(MainActivity.this, enabled, 8, 0, hour, minute);
        }

        @JavascriptInterface
        public void scheduleMorningAndNight(boolean enabled, int morningHour, int morningMinute, int nightHour, int nightMinute) {
            if (enabled) requestNotifPermissionIfNeeded();
            AegisReminderReceiver.scheduleMorningAndNight(MainActivity.this, enabled, morningHour, morningMinute, nightHour, nightMinute);
        }

        @JavascriptInterface
        public void saveBackup(String filename, String jsonContent) {
            pendingBackupContent = jsonContent;
            runOnUiThread(() -> {
                Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("application/json");
                intent.putExtra(Intent.EXTRA_TITLE, filename != null ? filename : "aegis_backup.json");
                try {
                    saveBackupLauncher.launch(intent);
                } catch (Exception e) {
                    Toast.makeText(MainActivity.this, "Não foi possível salvar o arquivo.", Toast.LENGTH_SHORT).show();
                }
            });
        }

        @JavascriptInterface
        public void downloadAndInstallApk(String urlStr, String version) {
            if (urlStr == null || !urlStr.startsWith("https://")) {
                notifyUpdateProgress(0, "URL inválida para atualização.", false, "invalid_url");
                return;
            }
            new Thread(() -> {
                HttpURLConnection conn = null;
                try {
                    notifyUpdateProgress(2, "Conectando ao servidor...", false, null);
                    String currentUrl = urlStr;
                    int redirects = 0;
                    while (redirects < 8) {
                        URL u = new URL(currentUrl);
                        conn = (HttpURLConnection) u.openConnection();
                        conn.setInstanceFollowRedirects(false);
                        conn.setConnectTimeout(15000);
                        conn.setReadTimeout(30000);
                        conn.setRequestProperty("User-Agent", "AegisSystem-Android-Updater/4.0.0");
                        int code = conn.getResponseCode();
                        if (code >= 300 && code < 400) {
                            String loc = conn.getHeaderField("Location");
                            conn.disconnect();
                            if (loc == null) throw new Exception("Redirecionamento inválido");
                            currentUrl = new URL(u, loc).toString();
                            redirects++;
                            continue;
                        }
                        if (code != 200) {
                            throw new Exception("Servidor retornou HTTP " + code);
                        }
                        break;
                    }
                    if (conn == null) throw new Exception("Falha de conexão");

                    File dir = new File(getCacheDir(), "updates");
                    if (!dir.exists()) dir.mkdirs();
                    String safeVer = (version == null ? "latest" : version).replaceAll("[^0-9A-Za-z._-]", "");
                    File apkFile = new File(dir, "AEGIS-" + safeVer + ".apk");

                    long total = conn.getContentLengthLong();
                    long received = 0;
                    int lastPct = -1;
                    byte[] buf = new byte[16384];
                    try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(apkFile)) {
                        int n;
                        while ((n = in.read(buf)) != -1) {
                            out.write(buf, 0, n);
                            received += n;
                            if (total > 0) {
                                int pct = (int) Math.min(99, (received * 100L) / total);
                                if (pct != lastPct) {
                                    lastPct = pct;
                                    notifyUpdateProgress(pct, "Baixando atualização... " + pct + "%", false, null);
                                }
                            }
                        }
                        out.flush();
                    }
                    launchApkInstaller(apkFile);
                } catch (Exception e) {
                    notifyUpdateProgress(0, "Erro no download: " + e.getMessage(), false, e.getMessage());
                } finally {
                    if (conn != null) conn.disconnect();
                }
            }).start();
        }
    }
}
