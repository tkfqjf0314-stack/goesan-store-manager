package com.ktgoesan.ledger;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * v2.6.0-g1 — 앱 안에서 새 버전 확인 · 내려받기 · 설치.
 *
 * <p>칠금점 2.6.0 래퍼의 UpdateChecker 를 괴산점용으로 옮겼다. 앱을 열면
 * {@code https://tkfqjf0314-stack.github.io/goesan-store-manager/version.json} 을 조용히 읽어
 * 이 앱(versionCode)보다 새 버전이 있으면 "새 버전 v… 가 나왔습니다" 창을 띄우고,
 * [업데이트]를 누르면 앱 안에서 APK 를 받아 설치 화면을 연다(캐시 폴더 → {@link KtFileProvider}).</p>
 *
 * <p>설치 파일이 이 앱(com.ktgoesan.ledger)이고 버전 코드가 맞는지 확인한 뒤에만 설치 화면을 연다.
 * "나중에"를 누르면 12시간 동안 그 버전 안내를 다시 띄우지 않는다.</p>
 */
public final class UpdateChecker {

    private static final long FIRST_DELAY_MS = 1800L;
    private static final String PREFS = "kt_update_checker";
    private static final long SNOOZE_MS = 12L * 60L * 60L * 1000L; // 12시간
    private static final String UA = "KTGoesanUpdate/1.0";
    private static final Handler UI = new Handler(Looper.getMainLooper());

    private static boolean checking = false;
    private static String pendingApkPath = null;

    private UpdateChecker() {
    }

    /** 앱을 열면 1.8초 뒤 조용히 확인한다 — 새 버전이 없으면 아무것도 하지 않는다. */
    public static void checkOnLaunch(final Activity activity, final String versionJsonUrl) {
        if (activity == null) return;
        UI.postDelayed(() -> checkNow(activity, versionJsonUrl, false), FIRST_DELAY_MS);
    }

    /** userAsked=true 면 최신이거나 확인에 실패해도 토스트로 알려 준다. */
    public static void checkNow(final Activity activity, final String versionJsonUrl, final boolean userAsked) {
        if (activity == null || activity.isFinishing() || checking) return;
        checking = true;
        final int current = currentVersionCode(activity);
        new Thread(() -> {
            JSONObject json = null;
            Throwable error = null;
            try {
                json = new JSONObject(httpGetText(versionJsonUrl, 8000));
            } catch (Throwable t) {
                error = t;
            }
            final JSONObject obj = json;
            final Throwable err = error;
            UI.post(() -> {
                checking = false;
                if (activity.isFinishing()) return;
                if (err != null || obj == null) {
                    if (userAsked) toast(activity, "업데이트 정보를 확인하지 못했습니다.");
                    return;
                }
                int code = obj.optInt("versionCode", 0);
                String name = obj.optString("versionName", "");
                String apkUrl = obj.optString("apkUrl", "");
                String notes = obj.optString("notes", "");
                if (code <= 0 || apkUrl.isEmpty()) return;
                if (code <= current) {
                    if (userAsked) toast(activity, "지금이 최신 버전입니다.");
                    return;
                }
                if (userAsked || !isSnoozed(activity, code)) {
                    showUpdateDialog(activity, versionJsonUrl, code, name, apkUrl, notes);
                }
            });
        }).start();
    }

    private static void showUpdateDialog(final Activity activity, final String versionJsonUrl,
                                         final int code, final String name, final String apkUrl,
                                         String notes) {
        if (activity.isFinishing()) return;
        StringBuilder sb = new StringBuilder();
        if (notes != null && !notes.trim().isEmpty()) {
            sb.append(notes.trim()).append("\n\n");
        }
        sb.append("앱 안에서 내려받아 바로 설치합니다.\n설치 파일 크기는 약 1~3MB 입니다.");
        new AlertDialog.Builder(activity)
                .setTitle("새 버전 v" + (name.isEmpty() ? String.valueOf(code) : name) + "가 나왔습니다")
                .setMessage(sb.toString())
                .setPositiveButton("업데이트", (dialog, which) ->
                        startDownload(activity, versionJsonUrl, code, name, apkUrl))
                .setNegativeButton("나중에", (dialog, which) -> snooze(activity, code))
                .show();
    }

    private static void startDownload(final Activity activity, final String versionJsonUrl,
                                      final int versionCode, String versionName, final String apkUrl) {
        if (activity.isFinishing()) return;
        final String absolute = absoluteUrl(versionJsonUrl, apkUrl);
        File dir = new File(activity.getCacheDir(), "update");
        if (!dir.exists()) dir.mkdirs();
        final File part = new File(dir, "update.apk.part");
        final File dest = new File(dir, "update.apk");

        final ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(0);
        final TextView pct = new TextView(activity);
        pct.setText("0%");
        pct.setTextSize(13f);
        pct.setTextColor(Color.parseColor("#475569"));
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 20);
        box.setPadding(pad, pad / 2, pad, 0);
        TextView title = new TextView(activity);
        String vn = (versionName == null || versionName.isEmpty()) ? String.valueOf(versionCode) : versionName;
        title.setText("새 버전 v" + vn + " 내려받는 중…");
        title.setTextSize(15f);
        title.setTextColor(Color.parseColor("#0f172a"));
        title.setPadding(0, 0, 0, dp(activity, 10));
        box.addView(title, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(pct, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(box)
                .setCancelable(false)
                .setNegativeButton("취소", null)
                .create();
        dialog.show();
        final boolean[] cancelled = {false};
        final boolean[] done = {false};
        dialog.setOnDismissListener(d -> {
            if (!done[0]) cancelled[0] = true;
        });

        new Thread(() -> {
            HttpURLConnection conn = null;
            InputStream in = null;
            OutputStream out = null;
            String fail = null;
            try {
                conn = openConnection(absolute, 15000, 30000);
                int response = conn.getResponseCode();
                if (response != 200) {
                    fail = "서버 응답 " + response + " — 잠시 뒤 다시 시도해 주세요.";
                } else {
                    long total = conn.getContentLengthLong();
                    in = conn.getInputStream();
                    out = new FileOutputStream(part);
                    byte[] buf = new byte[16384];
                    long got = 0;
                    int lastPct = -1;
                    int n;
                    while (!cancelled[0] && (n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        got += n;
                        if (total > 0) {
                            final int p = (int) Math.min(100L, got * 100L / total);
                            if (p != lastPct) {
                                lastPct = p;
                                UI.post(() -> {
                                    if (cancelled[0]) return;
                                    bar.setProgress(p);
                                    pct.setText(p + "%");
                                });
                            }
                        }
                    }
                    out.flush();
                    out.close();
                    out = null;
                    if (cancelled[0]) {
                        part.delete();
                    } else if (part.length() <= 0) {
                        fail = "다운로드에 실패했습니다.";
                        part.delete();
                    } else {
                        if (dest.exists()) dest.delete();
                        if (!part.renameTo(dest)) {
                            fail = "파일을 저장하지 못했습니다.";
                            part.delete();
                        }
                    }
                }
            } catch (Throwable t) {
                fail = "네트워크 오류 — " + t.getClass().getSimpleName();
                try { part.delete(); } catch (Throwable ignored) {}
            } finally {
                closeQuietly(in);
                closeQuietly(out);
                if (conn != null) conn.disconnect();
            }
            final String message = fail;
            final boolean ok = message == null && dest.exists() && dest.length() > 0;
            UI.post(() -> {
                done[0] = true;
                if (!activity.isFinishing()) {
                    try { dialog.dismiss(); } catch (Throwable ignored) {}
                }
                if (activity.isFinishing()) return;
                if (ok) confirmAndInstall(activity, dest, versionCode);
                else if (message != null) toast(activity, message);
            });
        }).start();
    }

    private static void confirmAndInstall(final Activity activity, File file, int versionCode) {
        String problem = apkProblem(activity, file, versionCode);
        if (problem != null) {
            toast(activity, problem);
        } else if (!canInstall(activity)) {
            pendingApkPath = file.getAbsolutePath();
            new AlertDialog.Builder(activity)
                    .setTitle("설치 허용이 필요합니다")
                    .setMessage("업데이트를 설치하려면 설정에서 이 앱의 ‘이 출처 허용’을 켜야 합니다.\n설정을 열어 허용해 주세요. 돌아오면 설치 화면이 바로 열립니다.")
                    .setPositiveButton("설정 열기", (dialog, which) -> openUnknownSourcesSettings(activity))
                    .setNegativeButton("나중에", (dialog, which) ->
                            toast(activity, "설정에서 ‘이 출처 허용’을 켜면 [업데이트]를 다시 눌러 주세요."))
                    .show();
        } else {
            installApk(activity, file);
        }
    }

    private static void installApk(Activity activity, File file) {
        try {
            Uri uri = KtFileProvider.uriForCacheFile(activity, file);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            activity.startActivity(intent);
        } catch (Throwable e) {
            toast(activity, "설치 화면을 열지 못했습니다. 다시 시도해 주세요.");
        }
    }

    /** ‘이 출처 허용’ 설정에서 돌아오면 받아 둔 APK 설치 화면을 바로 연다. */
    public static void onActivityResume(Activity activity) {
        if (pendingApkPath == null || activity == null || activity.isFinishing()) return;
        File file = new File(pendingApkPath);
        if (!file.exists()) {
            pendingApkPath = null;
        } else if (canInstall(activity)) {
            pendingApkPath = null;
            installApk(activity, file);
        }
    }

    private static void openUnknownSourcesSettings(Activity activity) {
        try {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    activity.startActivity(new Intent(
                            "android.settings.MANAGE_UNKNOWN_APP_SOURCES",
                            Uri.parse("package:" + activity.getPackageName())));
                } else {
                    activity.startActivity(new Intent("android.settings.SECURITY_SETTINGS"));
                }
            } catch (Throwable ignored) {
                activity.startActivity(new Intent("android.settings.SETTINGS"));
            }
        } catch (Throwable e) {
            toast(activity, "설정을 열지 못했습니다. 설정 → 앱 → 이 앱 → 출처 허용을 켜 주세요.");
        }
    }

    private static boolean canInstall(Activity activity) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                return activity.getPackageManager().canRequestPackageInstalls();
            }
        } catch (Throwable ignored) {
        }
        return true;
    }

    private static String apkProblem(Activity activity, File file, int versionCode) {
        if (!file.exists() || file.length() < 1024) {
            return "내려받은 파일이 비어 있습니다. 다시 시도해 주세요.";
        }
        try {
            PackageInfo info = activity.getPackageManager().getPackageArchiveInfo(file.getAbsolutePath(), 0);
            if (info == null) {
                return "내려받은 파일을 열 수 없습니다. 다시 시도해 주세요.";
            }
            if (!activity.getPackageName().equals(info.packageName)) {
                return "내려받은 파일이 이 앱의 설치 파일이 아닙니다.";
            }
            int code = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                    ? (int) info.getLongVersionCode() : info.versionCode;
            if (code < versionCode) {
                return "내려받은 파일의 버전이 맞지 않습니다. 다시 시도해 주세요.";
            }
            return null;
        } catch (Throwable ignored) {
            return "내려받은 파일을 확인하지 못했습니다. 다시 시도해 주세요.";
        }
    }

    @SuppressWarnings("deprecation")
    private static int currentVersionCode(Activity activity) {
        try {
            PackageInfo info = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
            return (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
                    ? (int) info.getLongVersionCode() : info.versionCode;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    private static boolean isSnoozed(Activity activity, int versionCode) {
        try {
            SharedPreferences sp = activity.getSharedPreferences(PREFS, 0);
            return sp.getLong("snooze_" + versionCode, 0L) > System.currentTimeMillis();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void snooze(Activity activity, int versionCode) {
        try {
            activity.getSharedPreferences(PREFS, 0).edit()
                    .putLong("snooze_" + versionCode, System.currentTimeMillis() + SNOOZE_MS)
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    private static String absoluteUrl(String base, String relative) {
        try {
            return new URL(new URL(base), relative).toString();
        } catch (Throwable ignored) {
            return relative;
        }
    }

    private static HttpURLConnection openConnection(String url, int connectMs, int readMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(connectMs);
        conn.setReadTimeout(readMs);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", UA);
        conn.setRequestProperty("Accept", "*/*");
        conn.setRequestProperty("Cache-Control", "no-cache");
        return conn;
    }

    private static String httpGetText(String url, int timeoutMs) throws Exception {
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            conn = openConnection(url, timeoutMs, timeoutMs);
            int response = conn.getResponseCode();
            if (response != 200) {
                throw new IllegalStateException("HTTP " + response);
            }
            in = conn.getInputStream();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int total = 0;
            int n;
            while ((n = in.read(chunk)) > 0 && total <= 65536) {
                buf.write(chunk, 0, n);
                total += n;
            }
            return new String(buf.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            closeQuietly(in);
            if (conn != null) conn.disconnect();
        }
    }

    private static void closeQuietly(Closeable c) {
        if (c != null) {
            try { c.close(); } catch (Throwable ignored) {}
        }
    }

    private static void toast(final Activity activity, final String message) {
        UI.post(() -> {
            if (activity.isFinishing()) return;
            Toast.makeText(activity, message, Toast.LENGTH_SHORT).show();
        });
    }

    private static int dp(Activity activity, int value) {
        return (int) (value * activity.getResources().getDisplayMetrics().density + 0.5f);
    }
}
