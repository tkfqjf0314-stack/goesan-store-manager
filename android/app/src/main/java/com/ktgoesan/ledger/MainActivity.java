package com.ktgoesan.ledger;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.print.PrintAttributes;
import android.print.PrintManager;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * KT 텔나라네트웍 괴산점 개통장부 — 캡처 방지 안드로이드 앱.
 *
 * <p>웹 장부(https://tkfqjf0314-stack.github.io/goesan-store-manager/)를 WebView로 띄우되
 * FLAG_SECURE로 스크린샷·화면 녹화·최근 앱 미리보기를 차단한다.</p>
 *
 * <p>v2.1.3 — 새 주소(Cloudflare Pages)로 옮기고, 매장 비밀번호 게이트가 세우는
 * {@code ktgate} 쿠키(90일)를 WebView 가 그대로 받아 두도록 쿠키 저장을 확실히 한다.
 * 비밀번호는 첫 접속 때 한 번 직접 입력하며 앱 코드에는 넣지 않는다.</p>
 *
 * <p>v2.6.0-g1 (2026-12-29) — 칠금점 2.6.0 래퍼의 두 기능을 괴산점용으로 옮겼다.
 * ① 사용자가 고른 폴더(SAF)에 저장 — {@code saveFileTo(name, mime, base64, "#pay")},
 * {@code resetSaveFolder()}, {@code hasSaveFolder()} (동작은 아래 폴더 저장 절).
 * ② 앱 안 업데이트 확인 — {@link UpdateChecker} 가 version.json 을 보고 새 버전을 알린다.</p>
 */
public class MainActivity extends Activity {

    private static final String APP_URL = "https://tkfqjf0314-stack.github.io/goesan-store-manager/";
    private static final String APP_HOST = "tkfqjf0314-stack.github.io";
    /** 깃허브 페이지 하위 경로 — 이 경로 안에서만 앱 안에서 연다. */
    private static final String APP_PATH = "/goesan-store-manager";
    private static final String UA_SUFFIX = " KTGoesanLedgerApp/2.6.0";
    private static final String BRIDGE_NAME = "KTChilgeumApp";
    /** v2.6.0-g1 — 웹이 쓰는 새 이름. KTChilgeumApp 과 같은 AppBridge 를 가리킨다. */
    private static final String GOESAN_BRIDGE_NAME = "KTGoesanApp";
    /** v2.6.0-g1 — 앱 안 업데이트 확인이 읽는 주소(깃허브 페이지 루트) */
    private static final String VERSION_JSON_URL =
            "https://tkfqjf0314-stack.github.io/goesan-store-manager/version.json";
    /** v2 — 웹 장부가 관리자 모드에서만 캡처를 허용하도록 부르는 다리 */
    private static final String SECURE_BRIDGE_NAME = "KtSecure";
    /** v2.1 — 관리자 새 개통 알림 다리(웹 v82). 기존 KTChilgeumApp 에도 같은 함수가 있다. */
    private static final String STORE_BRIDGE_NAME = "KTStoreBridge";
    /** v2.1.2 — 관리자 지문(생체인증) 다리. 기본은 꺼짐 — 등록한 기기에서만 동작한다. */
    private static final String BIO_BRIDGE_NAME = "KTBiometric";
    private static final String SAVE_FOLDER = "KT괴산점개통장부";
    private static final int REQ_FILE_CHOOSER = 1001;
    private static final int REQ_WRITE_STORAGE = 1002;
    private static final int REQ_NOTIFICATIONS = 1003;
    /** v2.6.0-g1 — 저장 폴더(SAF tree) 고르기 */
    private static final int REQ_PICK_TREE = 1004;
    private static final long BACK_PRESS_WINDOW_MS = 2000L;
    /** v2.6.0-g1 — 고른 저장 폴더 기억 (종류별 키는 "save_tree_key:pay" 처럼) */
    private static final String PREFS = "kt_ledger_prefs";
    private static final String PREF_KEY_TREE = "save_tree_key:";
    private static final String PREF_TREE = "save_tree_uri";

    private WebView webView;
    private ProgressBar progressBar;
    /** 웹(applyRole)이 마지막으로 요청한 캡처 허용 상태 — 기본은 차단 */
    private boolean captureAllowed = false;
    private ValueCallback<Uri[]> pendingFileCallback;
    private long lastBackPressedAt = 0L;
    private boolean askedNotifications = false;
    /** v2.1.2 — 관리자 PIN(또는 지문)으로 관리자 모드에 들어간 시각 + 10분. 이 안에서만 지문 등록을 받는다. */
    private long adminSessionUntil = 0L;

    private String pendingSaveName;
    private String pendingSaveMime;
    private byte[] pendingSaveBytes;

    /* v2.6.0-g1 — 폴더 저장: 폴더 선택 창이 떠 있는 동안 들어온 저장 요청은 줄 세워 둔다 */
    private String pendingKey;          // "pay" · "ledger" · "ledger|우광걸" … (null 이면 일반 경로 저장)
    private String pendingTreePath;
    private String pendingTreeName;
    private String pendingTreeMime;
    private byte[] pendingTreeBytes;
    private boolean treePickerOpen = false;
    private boolean keyMode = false;    // true — 고른 폴더 안의 하위 폴더(직원·연도 등)를 찾는 중. 없으면 만들지 않고 다시 묻는다
    private boolean keyMissing = false;
    private final ArrayList<PendingSave> keyQueue = new ArrayList<>();

    private static final class PendingSave {
        final String key;
        final String path;
        final String name;
        final String mime;
        final byte[] bytes;

        PendingSave(String key, String path, String name, String mime, byte[] bytes) {
            this.key = key;
            this.path = path;
            this.name = name;
            this.mime = mime;
            this.bytes = bytes;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // ── 캡처·화면 녹화·최근 앱 미리보기 원천 차단 ──────────────────────────
        getWindow().setFlags(
                WindowManager.LayoutParams.FLAG_SECURE,
                WindowManager.LayoutParams.FLAG_SECURE);

        getWindow().setStatusBarColor(Color.parseColor("#0F4C81"));
        getWindow().setNavigationBarColor(Color.WHITE);

        /* v2.1 — 새 개통 알림 채널(store_alerts)을 만들어 두고, 켜져 있던 기기면 주기 확인을 다시 건다 */
        NotifyStore.createChannel(this);
        if (NotifyStore.enabled(this)) {
            NotifyStore.schedule(this);
        }
        int uiFlags = getWindow().getDecorView().getSystemUiVisibility();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            uiFlags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        }
        getWindow().getDecorView().setSystemUiVisibility(uiFlags);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.WHITE);
        root.setFitsSystemWindows(true);

        webView = new WebView(this);
        root.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams progressParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
        progressParams.gravity = Gravity.TOP;
        root.addView(progressBar, progressParams);

        setContentView(root);

        configureWebView();

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        } else {
            webView.loadUrl(APP_URL);
        }
        /* v2.6.0-g1 — 앱을 열 때 새 버전이 있는지 조용히 확인한다(있으면 다이얼로그) */
        UpdateChecker.checkOnLaunch(this, VERSION_JSON_URL);
    }

    // ──────────────────────────────────────────────────────────── WebView 설정

    @SuppressWarnings("deprecation")
    private void configureWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setAllowContentAccess(true);
        settings.setAllowFileAccess(false);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setSupportMultipleWindows(false);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setMediaPlaybackRequiresUserGesture(true);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);
        settings.setUserAgentString(settings.getUserAgentString() + UA_SUFFIX);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        }

        CookieManager.getInstance().setAcceptCookie(true);

        webView.addJavascriptInterface(new AppBridge(), BRIDGE_NAME);
        /* v2.6.0-g1 — 새 이름 KTGoesanApp 에도 같은 다리를 건다 */
        webView.addJavascriptInterface(new AppBridge(), GOESAN_BRIDGE_NAME);
        webView.addJavascriptInterface(new SecureBridge(), SECURE_BRIDGE_NAME);
        webView.addJavascriptInterface(new StoreBridge(), STORE_BRIDGE_NAME);
        webView.addJavascriptInterface(new BiometricBridge(), BIO_BRIDGE_NAME);
        webView.setWebViewClient(new AppWebViewClient());
        webView.setWebChromeClient(new AppChromeClient());
        webView.setDownloadListener(new AppDownloadListener());
        webView.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
        webView.setBackgroundColor(Color.WHITE);
    }

    /** window.print() / Blob 다운로드 / data: 다운로드 가로채기 스크립트. */
    private static final String BRIDGE_JS =
            "(function(){"
            + "if(window.__ktLedgerHooked){return;}window.__ktLedgerHooked=true;"
            + "var B=window." + BRIDGE_NAME + ";"
            + "var origPrint=window.print?window.print.bind(window):null;"
            + "try{window.print=function(){try{if(B&&B.printPage){B.printPage();return;}}catch(e){}"
            + "if(origPrint){try{origPrint();}catch(e){}}};}catch(e){}"
            + "var blobMap={};"
            + "try{var oc=URL.createObjectURL?URL.createObjectURL.bind(URL):null;"
            + "if(oc){URL.createObjectURL=function(o){var u=oc(o);try{if(o&&(o instanceof Blob)){blobMap[u]=o;}}catch(e){}return u;};}}catch(e){}"
            + "try{var orv=URL.revokeObjectURL?URL.revokeObjectURL.bind(URL):null;"
            + "if(orv){URL.revokeObjectURL=function(u){setTimeout(function(){try{orv(u);}catch(e){}try{delete blobMap[u];}catch(e){}},30000);};}}catch(e){}"
            + "function b64(blob,cb){try{var fr=new FileReader();"
            + "fr.onload=function(){var s=String(fr.result||'');var i=s.indexOf(',');cb(i<0?'':s.substring(i+1));};"
            + "fr.onerror=function(){cb('');};fr.readAsDataURL(blob);}catch(e){cb('');}}"
            + "function saveBlob(blob,name){if(!blob||!B||!B.saveFile)return;"
            + "var mime=blob.type||'application/octet-stream';"
            + "b64(blob,function(d){try{if(!d){if(B.toast)B.toast('파일을 읽지 못했습니다.');return;}"
            + "B.saveFile(name||'download',mime,d);}catch(e){}});}"
            + "function nameOf(a){var n=a.getAttribute('download');"
            + "if(!n){try{n=decodeURIComponent((a.getAttribute('href')||'').split('/').pop().split('?')[0]);}catch(e){n='';}}"
            + "return (n&&n!=='')?n:'download';}"
            + "var DOWNLOADABLE=/(json|csv|xlsx|xls|zip|txt|octet-stream|excel|ms-|pdf)/i;"
            + "document.addEventListener('click',function(ev){"
            + "var a=null;try{var el=ev.target;a=(el&&el.closest)?el.closest('a'):null;}catch(e){a=null;}"
            + "if(!a)return;"
            + "var href=a.getAttribute('href')||'';"
            + "var hasDl=a.hasAttribute?a.hasAttribute('download'):false;"
            + "var isBlob=href.indexOf('blob:')===0;"
            + "if(isBlob){var blob=blobMap[href];"
            + "var ok=hasDl||(a.target!=='_blank'&&blob&&DOWNLOADABLE.test(blob.type||''));"
            + "if(!ok)return;"
            + "ev.preventDefault();ev.stopPropagation();"
            + "if(blob){saveBlob(blob,nameOf(a));return;}"
            + "try{fetch(href).then(function(r){return r.blob();}).then(function(b){saveBlob(b,nameOf(a));})"
            + ".catch(function(){try{if(B&&B.toast)B.toast('파일을 저장하지 못했습니다.');}catch(e){}});}"
            + "catch(e){try{if(B&&B.toast)B.toast('파일을 저장하지 못했습니다.');}catch(e2){}}return;}"
            + "if(href.indexOf('data:')===0&&hasDl){ev.preventDefault();ev.stopPropagation();"
            + "try{var c=href.indexOf(',');var head=href.substring(5,c);var mime=(head.split(';')[0]||'application/octet-stream');"
            + "var body=href.substring(c+1);"
            + "if(B&&B.saveFile){if(head.indexOf('base64')>=0){B.saveFile(nameOf(a),mime,body);}"
            + "else{B.saveFile(nameOf(a),mime,btoa(unescape(encodeURIComponent(decodeURIComponent(body)))));}}}"
            + "catch(e){}return;}"
            + "},true);"
            + "})();";

    // ──────────────────────────────────────────────────────────── 내부 클래스들

    private class AppWebViewClient extends WebViewClient {

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            return handleUri(request != null ? request.getUrl() : null);
        }

        @Override
        @SuppressWarnings("deprecation")
        public boolean shouldOverrideUrlLoading(WebView view, String url) {
            return handleUri(Uri.parse(url));
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            view.evaluateJavascript(BRIDGE_JS, null);
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            if (request != null && request.isForMainFrame()) {
                showOfflinePage();
            }
        }

        @Override
        @SuppressWarnings("deprecation")
        public void onReceivedError(WebView view, int errorCode, String description, String failingUrl) {
            showOfflinePage();
        }
    }

    /** 인터넷이 끊겼을 때 크롬 오류 화면 대신 장부 톤의 안내 화면을 보여준다. */
    private void showOfflinePage() {
        String html = "<!DOCTYPE html><html lang='ko'><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>연결 안 됨</title><style>"
                + "html,body{margin:0;height:100%;background:#f8fafc;color:#0f172a;"
                + "font-family:-apple-system,BlinkMacSystemFont,'Malgun Gothic',sans-serif;}"
                + ".wrap{min-height:100%;display:flex;flex-direction:column;align-items:center;"
                + "justify-content:center;gap:14px;padding:28px;text-align:center;}"
                + ".logo{width:64px;height:64px;border-radius:18px;background:#0F4C81;color:#fff;"
                + "font-weight:800;font-size:24px;display:flex;align-items:center;"
                + "justify-content:center;letter-spacing:.5px;}"
                + "h1{font-size:18px;margin:4px 0 0;}"
                + "p{margin:0;color:#475569;font-size:14px;line-height:1.55;}"
                + "a.retry{margin-top:10px;display:inline-block;padding:12px 22px;border-radius:999px;"
                + "background:#0F4C81;color:#fff;text-decoration:none;font-weight:700;font-size:15px;}"
                + ".hint{font-size:12px;color:#94a3b8;}"
                + "</style></head><body><div class='wrap'>"
                + "<div class='logo'>KT</div>"
                + "<h1>인터넷에 연결할 수 없습니다</h1>"
                + "<p>KT 텔나라네트웍 괴산점 개통장부를 불러오지 못했습니다.<br>"
                + "Wi-Fi 또는 데이터 연결을 확인해 주세요.</p>"
                + "<a class='retry' href='" + APP_URL + "'>다시 시도</a>"
                + "<p class='hint'>KT 텔나라네트웍 괴산점</p>"
                + "</div></body></html>";
        webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
    }

    private class AppChromeClient extends WebChromeClient {

        @Override
        public void onProgressChanged(WebView view, int newProgress) {
            progressBar.setProgress(newProgress);
            if (newProgress >= 100) {
                progressBar.setVisibility(View.GONE);
            } else {
                progressBar.setVisibility(View.VISIBLE);
            }
        }

        @Override
        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> filePathCallback,
                                         FileChooserParams fileChooserParams) {
            if (pendingFileCallback != null) {
                pendingFileCallback.onReceiveValue(null);
            }
            pendingFileCallback = filePathCallback;

            Intent intent = null;
            try {
                intent = fileChooserParams.createIntent();
            } catch (Exception ignored) {
                intent = null;
            }
            if (intent == null) {
                intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
            }
            if (fileChooserParams.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) {
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            }

            try {
                startActivityForResult(Intent.createChooser(intent, "파일 선택"), REQ_FILE_CHOOSER);
            } catch (ActivityNotFoundException e) {
                pendingFileCallback = null;
                toast("파일을 고를 수 있는 앱을 찾지 못했습니다.");
                return false;
            }
            return true;
        }
    }

    private class AppDownloadListener implements DownloadListener {

        @Override
        public void onDownloadStart(String url, String userAgent, String contentDisposition,
                                    String mimeType, long contentLength) {
            if (url == null) {
                return;
            }
            if (url.startsWith("data:")) {
                handleDataUrl(url, mimeType);
                return;
            }
            if (url.startsWith("blob:")) {
                // blob은 페이지 안에서만 유효하므로 JS 가로채기(BRIDGE_JS)에서 처리한다.
                toast("파일 저장을 준비하지 못했습니다. 화면을 새로 고친 뒤 다시 시도해 주세요.");
                return;
            }
            try {
                String fileName = guessFileName(contentDisposition, url, mimeType);
                DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
                request.addRequestHeader("User-Agent",
                        (userAgent == null || userAgent.isEmpty())
                                ? webView.getSettings().getUserAgentString() : userAgent);
                // v2.1.3 — 매장 비밀번호 게이트(ktgate 쿠키) 안의 파일을 DownloadManager 로 받을 때도
                //          WebView 쿠키를 같이 보낸다. 없으면 "인증이 필요합니다" 401 본문이 파일로 저장된다.
                try {
                    String gateCookie = CookieManager.getInstance().getCookie(url);
                    if (gateCookie != null && !gateCookie.isEmpty()) {
                        request.addRequestHeader("Cookie", gateCookie);
                    }
                } catch (Throwable ignored) {
                }
                request.setMimeType(mimeType);
                request.setTitle(fileName);
                request.setNotificationVisibility(
                        DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
                DownloadManager manager = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                if (manager != null) {
                    manager.enqueue(request);
                    toast("다운로드를 시작했습니다: " + fileName);
                }
            } catch (Exception e) {
                openExternally(Uri.parse(url), Intent.ACTION_VIEW, "다운로드를 열 앱을 찾지 못했습니다.");
            }
        }
    }

    /** 웹 화면에서 호출하는 앱 기능(인쇄·파일 저장). */
    public class AppBridge {

        @JavascriptInterface
        public void printPage() {
            runOnUiThread(MainActivity.this::doPrint);
        }

        @JavascriptInterface
        public void saveFile(String name, String mime, String base64) {
            try {
                if (base64 == null || base64.isEmpty()) {
                    throw new IllegalArgumentException("빈 파일");
                }
                byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
                saveBytes(name, mime, bytes);
            } catch (Exception e) {
                toastAsync("파일을 저장하지 못했습니다: " + e.getMessage());
            }
        }

        /**
         * v2.6.0-g1 — 사용자가 고른 폴더(SAF)에 저장한다. 칠금점 2.6.0 의 saveFileTo 와 같은 모양.
         *
         * <ul>
         *   <li>{@code pathSpec} 이 {@code "#pay"} · {@code "#ledger"} · {@code "#ledger|우광걸"} 처럼
         *       # 으로 시작하면 <b>종류별 저장 폴더</b>를 쓴다(처음 한 번만 고르게 하고 기억한다).</li>
         *   <li>{@code "#종류|하위폴더"} 는 고른 폴더 안에서 그 이름의 하위 폴더를 찾아 그 안에 저장한다.
         *       하위 폴더가 없으면 만들지 않고 그 폴더를 고르게 다시 묻는다.</li>
         *   <li># 이 아니면 {@code "2026/우광걸"} 같은 상대 경로로 본다(없는 폴더는 만든다).</li>
         *   <li>고른 폴더가 없거나 저장에 실패하면 예전처럼 다운로드/KT괴산점개통장부 폴더에 저장한다.</li>
         * </ul>
         */
        @JavascriptInterface
        public void saveFileTo(final String name, final String mime, final String base64, final String pathSpec) {
            if (base64 == null || base64.isEmpty()) {
                throw new IllegalArgumentException("빈 파일");
            }
            try {
                final byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
                if (pathSpec != null && pathSpec.startsWith("#")) {
                    final String key = pathSpec.substring(1);
                    runOnUiThread(() -> saveToKeyOrAsk(key, name, mime, bytes));
                } else {
                    runOnUiThread(() -> saveToTreeOrAsk(pathSpec, name, mime, bytes));
                }
            } catch (Exception e) {
                toastAsync("파일을 저장하지 못했습니다: " + e.getMessage());
            }
        }

        /** v2.6.0-g1 — 기억해 둔 저장 폴더를 모두 지운다. 다음에 받을 때 다시 고른다. */
        @JavascriptInterface
        public void resetSaveFolder() {
            SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
            SharedPreferences.Editor ed = sp.edit().remove(PREF_TREE);
            for (String k : sp.getAll().keySet()) {
                if (k.startsWith(PREF_KEY_TREE)) ed.remove(k);
            }
            ed.apply();
            toastAsync("저장 폴더 설정을 모두 지웠습니다. 다음에 받을 때 다시 한 번 고릅니다.");
        }

        /** v2.6.0-g1 — 저장 폴더를 기억해 두었는지 */
        @JavascriptInterface
        public boolean hasSaveFolder() {
            return hasStoredSaveFolder();
        }

        @JavascriptInterface
        public void toast(String message) {
            toastAsync(message);
        }

        @JavascriptInterface
        public String appVersion() {
            return "2.6.0";
        }

        /** v2.1.1 — 알림·배터리·알람 상태(진단용 한 줄 JSON) */
        @JavascriptInterface
        public String notifyStatus() {
            return NotifyStore.statusJson(MainActivity.this);
        }

        /** v2.1.1 — 테스트 알림 */
        @JavascriptInterface
        public void notifyTest() {
            NotifyStore.notifyNow(MainActivity.this, "🔔 알림 테스트",
                    "이 알림이 보이면 앱 밖 알림이 정상입니다.");
        }

        /** v2.1.1 — 배터리 제한 풀기 설정 화면 */
        @JavascriptInterface
        public void requestBatteryExempt() {
            runOnUiThread(() -> {
                NotifyStore.prefs(MainActivity.this).edit().remove("batteryAsked").apply();
                NotifyStore.requestBatteryExemptIfNeeded(MainActivity.this);
            });
        }

        /** v2.1.1 — 알림 설정 화면 열기 */
        @JavascriptInterface
        public void openNotificationSettings() {
            NotifyStore.openNotificationSettings(MainActivity.this);
        }

        /* ── v2.1 — 관리자 새 개통 알림 (웹 v82) ───────────────────────── */

        /** 웹이 관리자 알림을 띄울 때 — 네이티브 상단 알림(채널 store_alerts) */
        @JavascriptInterface
        public void notify(String title, String body) {
            NotifyStore.notifyNow(MainActivity.this, title, body);
        }

        /**
         * 관리자 알림 켜짐/꺼짐 + 공용 장부 접속 정보(주소·매장 PIN·기기).
         * 앱을 닫아 둔 동안의 백그라운드 확인은 이 값으로만 동작한다.
         */
        @JavascriptInterface
        public void setAdminNotify(boolean on, String url, String pin, String deviceId, String name) {
            NotifyStore.setConfig(MainActivity.this, on, url, pin, deviceId, name);
            if (on) {
                runOnUiThread(() -> {
                    requestNotificationPermissionIfNeeded();
                    NotifyStore.requestBatteryExemptIfNeeded(MainActivity.this);
                });
            }
        }

        @JavascriptInterface
        public boolean isAdminNotify() {
            return NotifyStore.enabled(MainActivity.this);
        }

        /** 웹과 앱이 같은 기준선을 쓴다 — {seeded, seen:{id:수정일시}} */
        @JavascriptInterface
        public void setNotifySeen(String json) {
            NotifyStore.setSeenJson(MainActivity.this, json);
        }

        /** 앱이 닫혀 있는 동안 백그라인드 확인이 이미 알린 건 — 웹이 다시 울리지 않게 받아 간다 */
        @JavascriptInterface
        public String getNotifySeen() {
            return NotifyStore.seenJson(MainActivity.this);
        }

        /** 웹이 이미 띄운 건 — 다음 백그라운드 확인에서 또 울리지 않게 */
        @JavascriptInterface
        public void markNotified(String id, String stamp) {
            NotifyStore.markNotified(MainActivity.this, id, stamp);
        }
    }

    /** v2.1 — 웹 v82 가 쓰는 이름(window.KTStoreBridge). 하는 일은 AppBridge 와 같다. */
    public class StoreBridge {

        /** 앱이 닫혀 있는 동안 백그라인드 확인이 이미 알린 건 — 웹이 다시 울리지 않게 받아 간다 */
        @JavascriptInterface
        public String getNotifySeen() {
            return NotifyStore.seenJson(MainActivity.this);
        }

        @JavascriptInterface
        public void notify(String title, String body) {
            NotifyStore.notifyNow(MainActivity.this, title, body);
        }

        @JavascriptInterface
        public void setAdminNotify(boolean on, String url, String pin, String deviceId, String name) {
            NotifyStore.setConfig(MainActivity.this, on, url, pin, deviceId, name);
            if (on) {
                runOnUiThread(() -> {
                    requestNotificationPermissionIfNeeded();
                    NotifyStore.requestBatteryExemptIfNeeded(MainActivity.this);
                });
            }
        }

        @JavascriptInterface
        public boolean isAdminNotify() {
            return NotifyStore.enabled(MainActivity.this);
        }

        /** v2.1.1 — 알림·배터리·알람 상태(진단용 한 줄 JSON) */
        @JavascriptInterface
        public String notifyStatus() {
            return NotifyStore.statusJson(MainActivity.this);
        }

        /** v2.1.1 — 테스트 알림 */
        @JavascriptInterface
        public void notifyTest() {
            NotifyStore.notifyNow(MainActivity.this, "🔔 알림 테스트",
                    "이 알림이 보이면 앱 밖 알림이 정상입니다.");
        }

        /** v2.1.1 — 배터리 제한 풀기 설정 화면 */
        @JavascriptInterface
        public void requestBatteryExempt() {
            runOnUiThread(() -> {
                NotifyStore.prefs(MainActivity.this).edit().remove("batteryAsked").apply();
                NotifyStore.requestBatteryExemptIfNeeded(MainActivity.this);
            });
        }

        /** v2.1.1 — 알림 설정 화면 열기 */
        @JavascriptInterface
        public void openNotificationSettings() {
            NotifyStore.openNotificationSettings(MainActivity.this);
        }

        @JavascriptInterface
        public void setNotifySeen(String json) {
            NotifyStore.setSeenJson(MainActivity.this, json);
        }

        @JavascriptInterface
        public void markNotified(String id, String stamp) {
            NotifyStore.markNotified(MainActivity.this, id, stamp);
        }
    }

    /**
     * v2.1.2 — 관리자 지문(생체인증) 다리.
     *
     * <p>웹 장부가 부르는 이름은 {@code window.KTBiometric} 이다.</p>
     * <ul>
     *   <li>{@code state()} — 이 기기의 지문 상태(한 줄 JSON)</li>
     *   <li>{@code markAdminUnlocked()} — 관리자 PIN(또는 지문)으로 관리자 모드에 들어왔다고 알린다
     *       (앱을 켠 뒤 10분 안에만 지문 등록을 받는다)</li>
     *   <li>{@code prompt(id)} — 지문 확인 창. 결과는 {@code window.__ktBioCb(id, 상태)} 로 돌아온다</li>
     *   <li>{@code enable(id, name)} — 지문 확인을 한 번 통과하면 <b>이 기기에만</b> 등록</li>
     *   <li>{@code disable(id)} — 등록 해제(언제든)</li>
     * </ul>
     */
    public class BiometricBridge {

        @JavascriptInterface
        public String state() {
            try {
                return BiometricGate.stateJson(MainActivity.this);
            } catch (Throwable e) {
                return "{}";
            }
        }

        /** 관리자 PIN 또는 지문으로 관리자 모드에 들어온 직후 웹이 부른다 */
        @JavascriptInterface
        public void markAdminUnlocked() {
            adminSessionUntil = System.currentTimeMillis() + 10 * 60 * 1000L;
        }

        /** 관리자 모드를 잠그면 새 등록만 막는다 — 이미 켠 등록은 그대로 */
        @JavascriptInterface
        public void markAdminLocked() {
            adminSessionUntil = 0L;
        }

        /** 지문으로 관리자 모드 열기 — 등록된 기기에서만 창이 뜬다 */
        @JavascriptInterface
        public void prompt(final String cbId) {
            runOnUiThread(() -> {
                if (!BiometricGate.enabled(MainActivity.this)) {
                    bioResult(cbId, "off");
                    return;
                }
                BiometricGate.prompt(MainActivity.this,
                        "관리자 모드 열기",
                        "등록한 지문으로 관리자 모드를 엽니다",
                        "비밀번호로 열기",
                        code -> bioResult(cbId, BiometricGate.codeText(code)));
            });
        }

        /** 이 기기에서 지문으로 관리자 열기 켜기 — 지문 확인까지 통과해야 저장된다 */
        @JavascriptInterface
        public void enable(final String cbId, final String adminName) {
            runOnUiThread(() -> {
                if (System.currentTimeMillis() > adminSessionUntil) {
                    bioResult(cbId, "locked");
                    return;
                }
                if (!BiometricGate.hardwareReady(MainActivity.this)) {
                    bioResult(cbId, "unavailable");
                    return;
                }
                BiometricGate.prompt(MainActivity.this,
                        "지문으로 관리자 열기 켜기",
                        "이 기기에서 관리자 모드를 지문으로 엽니다 · 지문을 한 번 확인해 주세요",
                        "취소",
                        code -> {
                            if (code == BiometricGate.RESULT_OK) {
                                BiometricGate.markEnabled(MainActivity.this, adminName);
                                bioResult(cbId, "ok");
                            } else {
                                bioResult(cbId, BiometricGate.codeText(code));
                            }
                        });
            });
        }

        /** 이 기기의 지문 등록 해제 */
        @JavascriptInterface
        public void disable(final String cbId) {
            runOnUiThread(() -> {
                BiometricGate.disable(MainActivity.this);
                bioResult(cbId, "off");
            });
        }
    }

    /** 지문 창 결과를 웹으로 돌려준다 — window.__ktBioCb(id, 상태) */
    private void bioResult(final String cbId, final String status) {
        if (cbId == null || !cbId.matches("[A-Za-z0-9_-]{1,40}")) return;
        final String safeStatus = status == null ? "fail" : status.replaceAll("[^a-z]", "");
        final String js = "try{if(window.__ktBioCb){window.__ktBioCb('" + cbId + "','" + safeStatus + "');}}catch(e){}";
        runOnUiThread(() -> {
            if (webView != null) webView.evaluateJavascript(js, null);
        });
    }

    /**
     * v2 — 관리자 모드에서만 캡처(스크린샷·화면 녹화·최근 앱 미리보기)를 허용한다.
     *
     * <p>웹 장부의 applyRole() 이 역할이 바뀔 때마다
     * {@code window.KtSecure.setCaptureAllowed(isAdmin())} 를 부른다.
     * 관리자 PIN 으로 들어가면 true → FLAG_SECURE 해제, 직원 모드·10분 자동 잠금·수동 잠금이면
     * false → FLAG_SECURE 즉시 재적용.</p>
     */
    public class SecureBridge {

        @JavascriptInterface
        public void setCaptureAllowed(final boolean allowed) {
            captureAllowed = allowed;
            runOnUiThread(() -> applyCaptureFlag(allowed));
        }

        @JavascriptInterface
        public boolean isCaptureAllowed() {
            return captureAllowed;
        }
    }

    /** allowed=true 면 FLAG_SECURE 를 풀고, false 면 다시 건다. */
    private void applyCaptureFlag(boolean allowed) {
        if (allowed) {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
    }

    // ──────────────────────────────────────────────────────────── 동작 구현

    /** 같은 사이트는 WebView 안에서, 그 밖의 링크·전화·메일은 안드로이드 앱으로 넘긴다. */
    private boolean handleUri(Uri uri) {
        if (uri == null) {
            return false;
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.US);

        if ("http".equals(scheme) || "https".equals(scheme)) {
            String host = uri.getHost();
            String path = uri.getPath();
            boolean inApp = APP_HOST.equalsIgnoreCase(host)
                    && (path == null || path.isEmpty() || path.startsWith(APP_PATH));
            if (inApp) {
                return false;
            }
            openExternally(uri, Intent.ACTION_VIEW, "링크를 열 앱을 찾지 못했습니다.");
            return true;
        }

        if ("tel".equals(scheme)) {
            openExternally(uri, Intent.ACTION_DIAL, "전화 앱을 찾지 못했습니다.");
            return true;
        }
        if ("mailto".equals(scheme)) {
            openExternally(uri, Intent.ACTION_SENDTO, "메일 앱을 찾지 못했습니다.");
            return true;
        }
        if ("sms".equals(scheme) || "smsto".equals(scheme) || "mms".equals(scheme)) {
            openExternally(uri, Intent.ACTION_VIEW, "문자 앱을 찾지 못했습니다.");
            return true;
        }
        if ("intent".equals(scheme)) {
            try {
                Intent intent = Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME);
                startActivity(intent);
            } catch (Exception e) {
                toast("연결된 앱을 찾지 못했습니다.");
            }
            return true;
        }
        if ("blob".equals(scheme) || "data".equals(scheme) || "javascript".equals(scheme)) {
            return false;
        }
        // geo:, market:, kakaotalk: 등 그 밖의 앱 링크
        openExternally(uri, Intent.ACTION_VIEW, "연결된 앱을 찾지 못했습니다.");
        return true;
    }

    private void openExternally(Uri uri, String action, String failMessage) {
        try {
            Intent intent = new Intent(action, uri);
            if (!(Intent.ACTION_VIEW.equals(action))) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            toast(failMessage);
        } catch (Exception e) {
            toast(failMessage);
        }
    }

    private void doPrint() {
        try {
            PrintManager printManager = (PrintManager) getSystemService(Context.PRINT_SERVICE);
            String jobName = "KT 괴산점 개통장부";
            if (printManager != null) {
                printManager.print(jobName, webView.createPrintDocumentAdapter(jobName),
                        new PrintAttributes.Builder().build());
            }
        } catch (Exception e) {
            toast("인쇄 화면을 열지 못했습니다.");
        }
    }

    private void handleDataUrl(String url, String fallbackMime) {
        try {
            int comma = url.indexOf(',');
            String head = url.substring(5, comma);
            String mime = head.split(";")[0];
            if (mime.isEmpty()) {
                mime = (fallbackMime == null || fallbackMime.isEmpty())
                        ? "application/octet-stream" : fallbackMime;
            }
            String body = url.substring(comma + 1);
            byte[] bytes;
            if (head.contains("base64")) {
                bytes = Base64.decode(body, Base64.DEFAULT);
            } else {
                bytes = Uri.decode(body).getBytes("UTF-8");
            }
            saveBytes("download_" + timestamp() + extensionFor(mime), mime, bytes);
        } catch (Exception e) {
            toast("파일을 저장하지 못했습니다.");
        }
    }

    // ────────────────────────────────────────────────── 파일 저장 (Downloads)

    private void saveBytes(String name, String mime, byte[] bytes) {
        final String safeName = sanitizeFileName(
                (name == null || name.trim().isEmpty()) ? "download_" + timestamp() : name);
        final String safeMime = (mime == null || mime.trim().isEmpty())
                ? "application/octet-stream" : mime.trim();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, safeName);
                values.put(MediaStore.MediaColumns.MIME_TYPE, safeMime);
                values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/" + SAVE_FOLDER);
                values.put(MediaStore.MediaColumns.IS_PENDING, 1);

                Uri target = getContentResolver()
                        .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (target == null) {
                    toastAsync("저장 위치를 만들지 못했습니다.");
                    return;
                }
                try (OutputStream out = getContentResolver().openOutputStream(target)) {
                    if (out == null) {
                        throw new IllegalStateException("저장 통로를 열지 못했습니다.");
                    }
                    out.write(bytes);
                    out.flush();
                }
                values.clear();
                values.put(MediaStore.MediaColumns.IS_PENDING, 0);
                getContentResolver().update(target, values, null, null);
                toastAsync("저장했습니다: 다운로드/" + SAVE_FOLDER + "/" + safeName);
            } catch (Exception e) {
                toastAsync("파일을 저장하지 못했습니다: " + e.getMessage());
            }
            return;
        }

        // 안드로이드 9 이하: 공용 다운로드 폴더에 저장(권한 필요). 권한이 없으면 한 번 요청한다.
        if (checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            pendingSaveName = safeName;
            pendingSaveMime = safeMime;
            pendingSaveBytes = bytes;
            requestPermissions(
                    new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQ_WRITE_STORAGE);
            return;
        }
        writeToPublicDownloads(safeName, bytes);
    }

    private void writeToPublicDownloads(String safeName, byte[] bytes) {
        try {
            File dir = new File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    SAVE_FOLDER);
            if (!dir.exists() && !dir.mkdirs()) {
                throw new IllegalStateException("폴더를 만들지 못했습니다.");
            }
            File target = new File(dir, safeName);
            try (FileOutputStream out = new FileOutputStream(target)) {
                out.write(bytes);
                out.flush();
            }
            toastAsync("저장했습니다: 다운로드/" + SAVE_FOLDER + "/" + safeName);
        } catch (Exception e) {
            // 권한·경로 문제가 있으면 앱 전용 폴더에 저장한다.
            try {
                File fallbackDir = getExternalFilesDir(null);
                if (fallbackDir == null) {
                    toastAsync("파일을 저장하지 못했습니다.");
                    return;
                }
                File target = new File(fallbackDir, safeName);
                try (FileOutputStream out = new FileOutputStream(target)) {
                    out.write(bytes);
                    out.flush();
                }
                toastAsync("저장했습니다: " + target.getAbsolutePath());
            } catch (Exception e2) {
                toastAsync("파일을 저장하지 못했습니다.");
            }
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_NOTIFICATIONS) {
            /* v2.1.1 — 알림을 거부했으면 조용히 넘기지 않고 설정 화면으로 안내한다 */
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (!granted) {
                toastAsync("알림 권한이 없어 새 개통 알림이 뜨지 않습니다. 설정에서 알림을 허용해 주세요.");
                NotifyStore.openNotificationSettings(this);
            }
            return;
        }
        if (requestCode != REQ_WRITE_STORAGE) {
            return;
        }
        boolean granted = grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (pendingSaveBytes != null && pendingSaveName != null) {
            if (granted) {
                writeToPublicDownloads(pendingSaveName, pendingSaveBytes);
            } else {
                try {
                    File fallbackDir = getExternalFilesDir(null);
                    if (fallbackDir != null) {
                        File target = new File(fallbackDir, pendingSaveName);
                        try (FileOutputStream out = new FileOutputStream(target)) {
                            out.write(pendingSaveBytes);
                            out.flush();
                        }
                        toastAsync("저장했습니다: " + target.getAbsolutePath());
                    } else {
                        toastAsync("저장 권한이 없어 파일을 저장하지 못했습니다.");
                    }
                } catch (Exception e) {
                    toastAsync("파일을 저장하지 못했습니다.");
                }
            }
        }
        pendingSaveName = null;
        pendingSaveMime = null;
        pendingSaveBytes = null;
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        /* v2.6.0-g1 — 저장 폴더(SAF tree) 고르기 결과 */
        if (requestCode == REQ_PICK_TREE) {
            handleTreeResult(resultCode, data);
            return;
        }
        if (requestCode == REQ_FILE_CHOOSER) {
            if (pendingFileCallback == null) {
                super.onActivityResult(requestCode, resultCode, data);
                return;
            }
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int count = data.getClipData().getItemCount();
                    List<Uri> uris = new ArrayList<>();
                    for (int i = 0; i < count; i++) {
                        uris.add(data.getClipData().getItemAt(i).getUri());
                    }
                    results = uris.toArray(new Uri[0]);
                } else if (data.getData() != null) {
                    results = new Uri[]{data.getData()};
                }
            }
            pendingFileCallback.onReceiveValue(results);
            pendingFileCallback = null;
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    // ──────────────────────────────────────────────────────── 생명주기·뒤로가기

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastBackPressedAt < BACK_PRESS_WINDOW_MS) {
            super.onBackPressed();
            return;
        }
        lastBackPressedAt = now;
        toast("'뒤로'를 한 번 더 누르면 종료됩니다.");
    }

    @Override
    protected void onPause() {
        super.onPause();
        // v2 — 앱이 뒤로 가면 관리자 모드여도 최근 앱 미리보기에는 장부가 남지 않게 다시 가린다.
        //      돌아오면(onResume) 웹이 마지막으로 요청한 상태(관리자=허용)를 그대로 되살린다.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        // v2.1.3 — 매장 비밀번호 게이트 쿠키(90일)를 디스크에 바로 써 둔다.
        //          앱을 강제 종료해도 다음에 비밀번호를 다시 묻지 않게.
        try {
            CookieManager.getInstance().flush();
        } catch (Throwable ignored) {
        }
        if (webView != null) {
            webView.onPause();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        /* v2.6.0-g1 — 설치 허용 설정을 켜고 돌아오면 받아 둔 업데이트 설치 화면을 바로 연다 */
        UpdateChecker.onActivityResume(this);
        applyCaptureFlag(captureAllowed);
        /* v2.1 — 안드로이드 13+ 알림 권한은 한 번만 묻는다 */
        if (!askedNotifications) {
            askedNotifications = true;
            requestNotificationPermissionIfNeeded();
        }
        if (NotifyStore.enabled(this)) {
            NotifyStore.schedule(this);
            /* v2.1.1 — 알림 권한을 아직 허용하지 않았으면 다시 묻고, 배터리 제한은 한 번만 풀도록 부탁한다 */
            if (!NotifyStore.canNotify(this)) {
                requestNotificationPermissionIfNeeded();
            }
            NotifyStore.requestBatteryExemptIfNeeded(this);
        }
        if (webView != null) {
            webView.onResume();
        }
    }

    /** 안드로이드 13(API 33)+ POST_NOTIFICATIONS 런타임 권한 */
    @SuppressWarnings("deprecation")
    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < 33) {
            return;
        }
        if (checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQ_NOTIFICATIONS);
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
    protected void onDestroy() {
        if (webView != null) {
            webView.removeJavascriptInterface(BRIDGE_NAME);
            webView.removeJavascriptInterface(GOESAN_BRIDGE_NAME);
            webView.removeJavascriptInterface(SECURE_BRIDGE_NAME);
            webView.removeJavascriptInterface(STORE_BRIDGE_NAME);
            webView.removeJavascriptInterface(BIO_BRIDGE_NAME);
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    // ──────────────────────────────────────────────────────────────── 유틸리티

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private void toastAsync(String message) {
        if (message == null || message.isEmpty()) {
            return;
        }
        runOnUiThread(() -> Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show());
    }

    private String timestamp() {
        return new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.KOREA).format(new Date());
    }

    private String sanitizeFileName(String raw) {
        String name = raw.replaceAll("[\\\\/:*?\"<>|\\r\\n\\t]", "_").trim();
        if (name.isEmpty()) {
            name = "download_" + timestamp();
        }
        if (name.length() > 90) {
            String ext = "";
            int dot = name.lastIndexOf('.');
            if (dot > 0 && name.length() - dot <= 8) {
                ext = name.substring(dot);
                name = name.substring(0, dot);
            }
            name = name.substring(0, Math.max(1, 90 - ext.length())) + ext;
        }
        return name;
    }

    private String guessFileName(String contentDisposition, String url, String mimeType) {
        String name = null;
        if (contentDisposition != null) {
            String[] parts = contentDisposition.split(";");
            for (String part : parts) {
                String trimmed = part.trim();
                if (trimmed.toLowerCase(Locale.US).startsWith("filename*=")) {
                    String value = trimmed.substring("filename*=".length()).trim();
                    int quote = value.indexOf("''");
                    if (quote >= 0) {
                        value = value.substring(quote + 2);
                    }
                    try {
                        name = Uri.decode(value);
                    } catch (Exception ignored) {
                        name = value;
                    }
                    break;
                }
                if (trimmed.toLowerCase(Locale.US).startsWith("filename=")) {
                    name = trimmed.substring("filename=".length()).trim();
                    if (name.length() > 1 && name.startsWith("\"") && name.endsWith("\"")) {
                        name = name.substring(1, name.length() - 1);
                    }
                }
            }
        }
        if (name == null || name.isEmpty()) {
            String last = Uri.parse(url).getLastPathSegment();
            if (last != null && !last.isEmpty()) {
                name = last;
            }
        }
        if (name == null || name.isEmpty()) {
            name = "download_" + timestamp() + extensionFor(mimeType);
        }
        if (!name.contains(".")) {
            name = name + extensionFor(mimeType);
        }
        return sanitizeFileName(name);
    }

    private String extensionFor(String mimeType) {
        if (mimeType == null) {
            return "";
        }
        switch (mimeType.toLowerCase(Locale.US)) {
            case "application/json":
                return ".json";
            case "text/csv":
                return ".csv";
            case "text/plain":
                return ".txt";
            case "application/zip":
                return ".zip";
            case "application/pdf":
                return ".pdf";
            case "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet":
                return ".xlsx";
            case "application/vnd.ms-excel":
                return ".xls";
            default:
                return "";
        }
    }

    // ───────────────────────────────────────────── v2.6.0-g1 폴더 저장 (SAF)

    private boolean hasStoredSaveFolder() {
        SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (sp.getString(PREF_TREE, null) != null) return true;
        for (String k : sp.getAll().keySet()) {
            if (k.startsWith(PREF_KEY_TREE)) return true;
        }
        return false;
    }

    /** "pay" · "ledger|우광걸" → 종류 키("pay" · "ledger") */
    private static String keyRoot(String key) {
        int i = key.indexOf('|');
        return i >= 0 ? key.substring(0, i) : key;
    }

    /** "ledger|우광걸" → 하위 폴더 이름("우광걸"); 종류만 있으면 "" */
    private static String keySub(String key) {
        int i = key.indexOf('|');
        return i >= 0 ? key.substring(i + 1).trim() : "";
    }

    private static String keyLabel(String key) {
        String root = keyRoot(key);
        if ("pay".equals(root)) return "급여명세서는";
        if ("ledger".equals(root)) return "장부 엑셀·CSV·백업은";
        return "파일은";
    }

    private Intent newTreePickerIntent() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            intent.putExtra("android.provider.extra.INITIAL_URI",
                    DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents"));
        } catch (Exception ignored) {
        }
        return intent;
    }

    /** #키 저장 — 고른 폴더가 있으면 쓰고, 없거나 하위 폴더가 사라졌으면 폴더를 다시 묻는다. */
    private void saveToKeyOrAsk(String key, String name, String mime, byte[] bytes) {
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        String sub = keySub(key);

        /* 1) 하위 폴더(예: 직원 폴더)를 직접 고른 적이 있으면 그 폴더 안에 그대로 저장 */
        if (!sub.isEmpty()) {
            String direct = prefs.getString(PREF_KEY_TREE + key, null);
            if (direct != null) {
                if (writeKeyed(Uri.parse(direct), keyRoot(key), name, mime, bytes, false)) return;
                prefs.edit().remove(PREF_KEY_TREE + key).apply();
            }
        }

        /* 2) 종류별 저장 폴더가 있으면 그 안에서 하위 폴더를 찾는다 */
        String rootUri = prefs.getString(PREF_KEY_TREE + keyRoot(key), null);
        if (rootUri != null) {
            keyMissing = false;
            if (writeKeyed(Uri.parse(rootUri), key, name, mime, bytes, false)) return;
            if (keyMissing) {
                keyMissing = false;
                if (treePickerOpen) {
                    keyQueue.add(new PendingSave(key, null, name, mime, bytes));
                    return;
                }
                String treeName = "";
                try {
                    Uri u = Uri.parse(rootUri);
                    treeName = docName(u, DocumentsContract.getTreeDocumentId(u));
                } catch (Exception ignored) {
                }
                pendingKey = key;
                pendingTreePath = null;
                pendingTreeName = name;
                pendingTreeMime = mime;
                pendingTreeBytes = bytes;
                try {
                    toast("「" + treeName + "」 안에 「" + sub + "」 폴더가 없어요. 「" + sub + "」 폴더를 골라 주세요 → 「이 폴더 사용」");
                    treePickerOpen = true;
                    startActivityForResult(newTreePickerIntent(), REQ_PICK_TREE);
                } catch (Exception e) {
                    pendingKey = null;
                    pendingTreeBytes = null;
                    treePickerOpen = false;
                    saveBytes(name, mime, bytes);
                }
                return;
            }
            prefs.edit().remove(PREF_KEY_TREE + keyRoot(key)).apply();
        }

        /* 3) 아직 폴더를 고르지 않았으면 한 번만 묻는다 */
        if (treePickerOpen) {
            keyQueue.add(new PendingSave(key, null, name, mime, bytes));
            return;
        }
        pendingKey = key;
        pendingTreePath = null;
        pendingTreeName = name;
        pendingTreeMime = mime;
        pendingTreeBytes = bytes;
        try {
            toast(keyLabel(key) + " 저장할 폴더를 골라 주세요 (처음 한 번만) → 「이 폴더 사용」");
            treePickerOpen = true;
            startActivityForResult(newTreePickerIntent(), REQ_PICK_TREE);
        } catch (Exception e) {
            pendingKey = null;
            pendingTreeBytes = null;
            treePickerOpen = false;
            saveBytes(name, mime, bytes);
        }
    }

    /** # 없는 경로 저장("2026/우광걸" 등) — 고른 폴더 안에 없는 폴더는 만든다 */
    private void saveToTreeOrAsk(String path, String name, String mime, byte[] bytes) {
        if (treePickerOpen) {
            keyQueue.add(new PendingSave(null, path, name, mime, bytes));
            return;
        }
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        String uriStr = prefs.getString(PREF_TREE, null);
        if (uriStr != null && writeToTree(Uri.parse(uriStr), path, name, mime, bytes, false)) {
            return;
        }
        pendingKey = null;
        pendingTreePath = path;
        pendingTreeName = name;
        pendingTreeMime = mime;
        pendingTreeBytes = bytes;
        try {
            toast("파일을 저장할 폴더를 골라 주세요 (처음 한 번만) → 「이 폴더 사용」");
            treePickerOpen = true;
            startActivityForResult(newTreePickerIntent(), REQ_PICK_TREE);
        } catch (Exception e) {
            pendingTreeBytes = null;
            treePickerOpen = false;
            saveBytes(name, mime, bytes);
        }
    }

    private boolean writeKeyed(Uri treeUri, String key, String name, String mime, byte[] bytes, boolean fromPicker) {
        String sub = keySub(key);
        String path = sub.isEmpty() ? "" : "?" + sub + "|" + sub;
        keyMode = true;
        try {
            return writeToTree(treeUri, path, name, mime, bytes, fromPicker);
        } finally {
            keyMode = false;
        }
    }

    /** 폴더 선택 창 결과. 고른 폴더를 기억해 두고, 미뤄 둔 저장을 이어서 처리한다. */
    private void handleTreeResult(int resultCode, Intent data) {
        boolean wasKeyed = pendingKey != null;
        String key = pendingKey;
        String path = pendingTreePath;
        String name = pendingTreeName;
        String mime = pendingTreeMime;
        byte[] bytes = pendingTreeBytes;
        pendingKey = null;
        pendingTreePath = null;
        pendingTreeName = null;
        pendingTreeMime = null;
        pendingTreeBytes = null;
        treePickerOpen = false;

        Uri tree = (resultCode == RESULT_OK && data != null) ? data.getData() : null;
        if (tree == null) {
            if (bytes != null) saveBytes(name, mime, bytes);
            ArrayList<PendingSave> queued = new ArrayList<>(keyQueue);
            keyQueue.clear();
            for (PendingSave q : queued) {
                saveBytes(q.name, q.mime, q.bytes);
            }
            toast("폴더를 고르지 않아 다운로드 폴더에 저장했습니다.");
            return;
        }

        try {
            getContentResolver().takePersistableUriPermission(tree,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Exception ignored) {
        }
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

        if (wasKeyed) {
            String sub = keySub(key);
            String treeName = "";
            try {
                treeName = docName(tree, DocumentsContract.getTreeDocumentId(tree));
            } catch (Exception ignored) {
            }
            if (!sub.isEmpty() && squash(treeName).contains(squash(sub))) {
                /* 하위 폴더를 직접 골랐다 — 이 폴더를 그 키 전용으로 기억하고 그 안에 저장 */
                prefs.edit().putString(PREF_KEY_TREE + key, tree.toString()).apply();
                if (bytes != null && !writeKeyed(tree, keyRoot(key), name, mime, bytes, true)) {
                    toast("고른 폴더에 저장하지 못해 다운로드 폴더에 저장합니다.");
                    saveBytes(name, mime, bytes);
                }
            } else {
                keyMissing = false;
                boolean ok = false;
                if (bytes != null) {
                    ok = writeKeyed(tree, key, name, mime, bytes, true);
                }
                if (ok || sub.isEmpty()) {
                    /* 종류별 저장 폴더로 기억한다 */
                    prefs.edit().putString(PREF_KEY_TREE + keyRoot(key), tree.toString()).apply();
                }
                if (bytes != null && !ok) {
                    if (keyMissing) {
                        toast("「" + treeName + "」 안에 「" + sub + "」 폴더가 없어 다운로드 폴더에 저장했어요. 「" + sub + "」 폴더를 만들고 다시 받으면 거기 저장돼요.");
                    } else {
                        toast("고른 폴더에 저장하지 못해 다운로드 폴더에 저장합니다.");
                    }
                    saveBytes(name, mime, bytes);
                }
                keyMissing = false;
            }
        } else {
            prefs.edit().putString(PREF_TREE, tree.toString()).apply();
            if (bytes != null && !writeToTree(tree, path, name, mime, bytes, true)) {
                toast("고른 폴더에 저장하지 못해 다운로드 폴더에 저장합니다.");
                saveBytes(name, mime, bytes);
            }
        }

        /* 폴더를 고르는 동안 들어온 저장 요청 처리 */
        ArrayList<PendingSave> queued = new ArrayList<>(keyQueue);
        keyQueue.clear();
        for (PendingSave q : queued) {
            if (q.key != null) saveToKeyOrAsk(q.key, q.name, q.mime, q.bytes);
            else saveToTreeOrAsk(q.path, q.name, q.mime, q.bytes);
        }
    }

    private static String squash(String s) {
        if (s == null) return "";
        return s.replace(" ", "").replace("\u00A0", "");
    }

    private static boolean nameHas(String displayName, String[] tokens) {
        String sq = squash(displayName);
        if (tokens == null) return false;
        for (String t : tokens) {
            if (t != null && !t.isEmpty() && !sq.contains(squash(t))) return false;
        }
        return true;
    }

    private static String[] segTokens(String seg) {
        if (seg == null || seg.trim().isEmpty()) return null;
        if (seg.startsWith("?")) {
            int bar = seg.indexOf('|');
            String part = bar > 0 ? seg.substring(1, bar) : seg.substring(1);
            return part.split("\\+");
        }
        return new String[]{seg};
    }

    private String docName(Uri treeUri, String docId) {
        Cursor c = null;
        try {
            c = getContentResolver().query(
                    DocumentsContract.buildDocumentUriUsingTree(treeUri, docId),
                    new String[]{"_display_name"}, null, null, null);
            if (c != null && c.moveToFirst()) {
                String s = c.getString(0);
                return s == null ? "" : s;
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Exception ignored) {}
        }
        return "";
    }

    /** 고른 폴더 바로 아래의 자식 찾기 — exactName 이 있으면 이름이 같은 것, 없으면 tokens 가 모두 든 것 */
    private String findChild(Uri treeUri, String parentDocId, String exactName, String[] tokens, boolean wantDir) {
        Cursor c = null;
        try {
            c = getContentResolver().query(
                    DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId),
                    new String[]{
                            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            DocumentsContract.Document.COLUMN_MIME_TYPE
                    }, null, null, null);
            while (c != null && c.moveToNext()) {
                String id = c.getString(0);
                String display = c.getString(1);
                String type = c.getString(2);
                boolean isDir = DocumentsContract.Document.MIME_TYPE_DIR.equals(type);
                if (isDir != wantDir) continue;
                if (exactName != null) {
                    if (exactName.equals(display)) return id;
                } else if (tokens != null && nameHas(display, tokens)) {
                    return id;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) try { c.close(); } catch (Exception ignored) {}
        }
        return null;
    }

    /**
     * 고른 폴더(SAF tree) 안에 파일을 쓴다.
     *
     * @param pathSpec  "" 이면 고른 폴더 바로 아래. "?토큰|폴더이름" 조각을 / 로 이어 주면 그 폴더 안으로 들어간다.
     * @param fromPicker 방금 사용자가 고른 폴더인지(권한이 없으면 다운로드 폴더로 대신 저장)
     */
    private boolean writeToTree(Uri treeUri, String pathSpec, String name, String mime, byte[] bytes, boolean fromPicker) {
        String fileName = sanitizeFileName(
                (name == null || name.trim().isEmpty()) ? "download_" + timestamp() : name);
        String mimeType = (mime == null || mime.trim().isEmpty()) ? "application/octet-stream" : mime.trim();
        String fallbackName = name;
        try {
            String treeDocId = DocumentsContract.getTreeDocumentId(treeUri);
            String treeName = docName(treeUri, treeDocId);
            if (treeName.isEmpty() && !fromPicker) return false;
            StringBuilder displayPath = new StringBuilder(treeName);
            String[] segs = (pathSpec == null || pathSpec.isEmpty()) ? new String[0] : pathSpec.split("/");

            /* 경로 조각 가운데 고른 폴더 이름과 맞는 것이 있으면 그 다음 칸부터 들어간다 */
            int start = 0;
            for (int i = segs.length - 1; i >= 0; i--) {
                String[] tokens = segTokens(segs[i]);
                if (tokens != null && nameHas(treeName, tokens)) {
                    start = i + 1;
                    break;
                }
            }

            String currentId = treeDocId;
            for (int i = start; i < segs.length; i++) {
                String seg = segs[i];
                if (seg == null || seg.trim().isEmpty()) continue;
                String[] tokens = null;
                String display = seg;
                if (seg.startsWith("?")) {
                    int bar = seg.indexOf('|');
                    String tokPart = bar > 0 ? seg.substring(1, bar) : seg.substring(1);
                    display = bar > 0 ? seg.substring(bar + 1) : tokPart.replace("+", " ");
                    tokens = tokPart.split("\\+");
                }
                String childId = tokens != null
                        ? findChild(treeUri, currentId, null, tokens, true)
                        : findChild(treeUri, currentId, seg, null, true);
                if (childId == null) {
                    if (keyMode) {
                        /* 하위 폴더는 만들지 않는다 — 사용자가 그 폴더를 직접 고르게 다시 묻는다 */
                        keyMissing = true;
                        return false;
                    }
                    Uri created = DocumentsContract.createDocument(getContentResolver(),
                            DocumentsContract.buildDocumentUriUsingTree(treeUri, currentId),
                            DocumentsContract.Document.MIME_TYPE_DIR, display);
                    if (created == null) throw new IllegalStateException("폴더를 만들지 못했습니다");
                    childId = DocumentsContract.getDocumentId(created);
                }
                displayPath.append('/').append(docName(treeUri, childId));
                currentId = childId;
            }

            /* 같은 이름의 파일이 이미 있으면 받은 시각을 붙여 따로 저장한다 */
            if (findChild(treeUri, currentId, fileName, null, false) != null) {
                int dot = fileName.lastIndexOf('.');
                String base = dot > 0 ? fileName.substring(0, dot) : fileName;
                String ext = dot > 0 ? fileName.substring(dot) : "";
                String alt = base + "_받은시각 "
                        + new SimpleDateFormat("MMdd-HHmm", Locale.KOREA).format(new Date()) + ext;
                if (findChild(treeUri, currentId, alt, null, false) != null) {
                    alt = base + "_받은시각 "
                            + new SimpleDateFormat("MMdd-HHmmss", Locale.KOREA).format(new Date()) + ext;
                }
                fileName = alt;
            }

            Uri doc = DocumentsContract.createDocument(getContentResolver(),
                    DocumentsContract.buildDocumentUriUsingTree(treeUri, currentId), mimeType, fileName);
            if (doc == null) throw new IllegalStateException("파일을 만들지 못했습니다");
            OutputStream out = null;
            try {
                out = getContentResolver().openOutputStream(doc, "w");
                if (out == null) throw new IllegalStateException("저장 통로를 열지 못했습니다");
                out.write(bytes);
                out.flush();
            } finally {
                if (out != null) try { out.close(); } catch (Exception ignored) {}
            }
            toastAsync("저장했습니다: " + displayPath + "/" + fileName);
            return true;
        } catch (SecurityException se) {
            /* 기억해 둔 폴더 권한이 사라졌다 */
            if (!fromPicker) return false;
            toastAsync("폴더 권한이 없어 다운로드 폴더에 저장합니다.");
            saveBytes(fallbackName, mime, bytes);
            return true;
        } catch (Exception e) {
            toastAsync("고른 폴더에 저장하지 못해 다운로드 폴더에 저장합니다: " + e.getMessage());
            saveBytes(fallbackName, mime, bytes);
            return true;
        }
    }
}
