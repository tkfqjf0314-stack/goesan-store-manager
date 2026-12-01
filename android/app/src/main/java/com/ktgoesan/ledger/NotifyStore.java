package com.ktgoesan.ledger;

import android.app.Activity;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.provider.Settings;

import org.json.JSONObject;

import java.util.Calendar;
import java.util.Iterator;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * v2.1.1 — 관리자 새 개통 알림 보관함 + 백그라운드 확인 예약.
 *
 * <p>웹 장부(v82+)가 관리자 PIN을 통과한 기기에서만 {@code setAdminNotify(true, …)} 로 켜고,
 * 이 클래스의 SharedPreferences 에 <b>켜짐 여부 · 주소 · 매장 PIN · 기기 · 담당자 · 기준선(seen)</b> 을 담아 둔다.
 * 앱을 닫아 둔 동안에는 {@link NotifyTickReceiver} 의 알람이 깨어나 {@link NotifyJobService} 로 확인하고
 * 알림을 띄운다. (관리자 PIN 을 한 번도 넣지 않은 직원 폰은 {@code enabled=false} 라 아무 알림도 울리지 않는다.)</p>
 *
 * <p><b>v2.1.1 변경</b> — JobScheduler 주기 작업만으로는 절전(Doze)·대기 버킷에서 수 시간씩 밀려
 * "앱을 안 쓰면 알림이 안 온다"가 됐다. 그래서</p>
 * <ul>
 *   <li>{@code AlarmManager.setAndAllowWhileIdle} 로 15분마다 깨는 알람을 걸고(절전 중에도 울림),
 *       깨어날 때마다 다음 알람을 먼저 다시 건다({@link NotifyTickReceiver}).</li>
 *   <li>주기 작업(JobScheduler)은 보조로 계속 건다.</li>
 *   <li>부팅·앱 업데이트·시간 변경 뒤 알람을 다시 건다({@link NotifyBootReceiver}).</li>
 *   <li>수정일시의 시간대(KST/UTC/오프셋)를 제대로 읽고, 기기명 자리에 담당자명이 들어가던 것을 고쳤다.</li>
 * </ul>
 */
final class NotifyStore {

    static final String PREF = "kt_notify_v1";
    static final String CHANNEL_ID = "store_alerts";
    static final String CHANNEL_NAME = "새 개통 알림";
    static final int JOB_ID = 8201;          // 주기 확인(보조)
    static final int JOB_ONCE = 8202;        // 알람이 깨운 즉시 확인
    static final int ALARM_REQUEST = 8201;
    static final long INTERVAL_MS = 15 * 60 * 1000L;   // 15분
    static final String ACTION_TICK = "com.ktgoesan.ledger.NOTIFY_TICK";
    static final String ACTION_BOOT = "com.ktgoesan.ledger.NOTIFY_BOOT";

    private static final AtomicInteger notifySeq =
            new AtomicInteger((int) (System.currentTimeMillis() % 900000L));

    private NotifyStore() {
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    static boolean enabled(Context c) {
        return prefs(c).getBoolean("enabled", false);
    }

    static String url(Context c) {
        return prefs(c).getString("url", "");
    }

    static String pin(Context c) {
        return prefs(c).getString("pin", "");
    }

    static String deviceId(Context c) {
        return prefs(c).getString("deviceId", "");
    }

    /** 서버 '_접속기기' 시트의 기기명 — 기기 모델명(예: SM-S921N). 담당자명이 아니다. */
    static String deviceLabel(Context c) {
        String saved = prefs(c).getString("deviceLabel", "");
        if (saved != null && !saved.trim().isEmpty()) {
            return saved.trim();
        }
        return buildLabel();
    }

    /** 이 기기의 담당자 이름(웹이 넘겨 준 값). 서버의 name 칸에 들어간다. */
    static String ownerName(Context c) {
        return prefs(c).getString("owner", "");
    }

    /** 접속 기록용 UA (기기명만으로는 어느 폰인지 알기 어려워 함께 보낸다) */
    static String uaString() {
        return "Android " + Build.VERSION.RELEASE + "; " + buildLabel() + "; KTGoesanLedgerApp/2.1.3";
    }

    private static String buildLabel() {
        String maker = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim();
        String model = Build.MODEL == null ? "" : Build.MODEL.trim();
        if (maker.isEmpty()) {
            return model.isEmpty() ? "Android" : model;
        }
        if (model.isEmpty() || model.toLowerCase(Locale.US).startsWith(maker.toLowerCase(Locale.US))) {
            return model.isEmpty() ? maker : model;
        }
        return maker + " " + model;
    }

    /** 웹이 기준선({seeded, seen})을 JSON 문자열로 넘겨 준다 — 웹과 앱이 같은 기준을 쓴다. */
    static String seenJson(Context c) {
        return prefs(c).getString("seen", "");
    }

    static String monthsJson(Context c) {
        return prefs(c).getString("months", "");
    }

    /** setAdminNotify — 웹의 관리자 알림 설정을 그대로 받아 둔다. */
    static void setConfig(Context c, boolean on, String url, String pin, String deviceId, String name) {
        prefs(c).edit()
                .putBoolean("enabled", on)
                .putString("url", url == null ? "" : url)
                .putString("pin", pin == null ? "" : pin)
                .putString("deviceId", deviceId == null ? "" : deviceId)
                /* v2.1.1 — 서버가 기대하는 칸에 맞춘다: device=기기명, name=담당자명 */
                .putString("deviceLabel", buildLabel())
                .putString("owner", name == null ? "" : name.trim())
                .apply();
        if (on) {
            createChannel(c);
            schedule(c);
        } else {
            cancel(c);
            clearNotifications(c);
        }
    }

    /**
     * 웹과 앱이 쓰는 기준선을 합친다.
     *
     * <p>v2.1.1 — 예전에는 웹이 보낸 JSON 으로 통째로 바꿔, 웹이 아직 읽지 않은 달의 id 가 지워지면
     * 다음 확인에서 "새 기록"으로 다시 잡혀 알림이 몰아서 울렸다. 이제는 id 별로 더 최신 수정일시만 남긴다.</p>
     */
    static void setSeenJson(Context c, String json) {
        if (json == null || json.isEmpty()) {
            return;
        }
        try {
            JSONObject incoming = new JSONObject(json);
            JSONObject root = parseRoot(seenJson(c));
            JSONObject seen = root.optJSONObject("seen");
            if (seen == null) {
                seen = new JSONObject();
                root.put("seen", seen);
            }
            JSONObject fromWeb = incoming.optJSONObject("seen");
            if (fromWeb != null) {
                Iterator<String> keys = fromWeb.keys();
                while (keys.hasNext()) {
                    String id = keys.next();
                    String stamp = fromWeb.optString(id, "");
                    String prev = seen.has(id) ? seen.optString(id, "") : null;
                    if (prev == null || isNewer(stamp, prev)) {
                        seen.put(id, stamp);
                    }
                }
            }
            if (incoming.optBoolean("seeded", false)) {
                root.put("seeded", true);
            }
            prefs(c).edit().putString("seen", root.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    /** 웹이 알림을 띄운 건 — 앱 기준선도 같이 맞춰 두 번 울리지 않게 한다. */
    static synchronized void markNotified(Context c, String id, String stamp) {
        if (id == null || id.isEmpty()) {
            return;
        }
        try {
            JSONObject root = parseRoot(seenJson(c));
            JSONObject map = root.optJSONObject("seen");
            if (map == null) {
                map = new JSONObject();
                root.put("seen", map);
            }
            map.put(id, stamp == null ? "" : stamp);
            root.put("seeded", true);
            prefs(c).edit().putString("seen", root.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    static JSONObject parseRoot(String raw) {
        JSONObject root = new JSONObject();
        if (raw == null || raw.isEmpty()) {
            return root;
        }
        try {
            JSONObject d = new JSONObject(raw);
            if (d.optJSONObject("seen") == null) {
                d.put("seen", new JSONObject());
            }
            return d;
        } catch (Exception e) {
            return root;
        }
    }

    static void createChannel(Context c) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL_ID, CHANNEL_NAME,
                    NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("새 개통 등록 · 개통 수정 알림 (관리자 인증 기기에서만)");
            ch.enableVibration(true);
            ch.setShowBadge(true);
            nm.createNotificationChannel(ch);
        }
    }

    /** 알림을 실제로 띄울 수 있는 상태인가(권한·채널) */
    static boolean canNotify(Context c) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            return nm != null && nm.areNotificationsEnabled();
        } catch (Throwable e) {
            return false;
        }
    }

    /** 상단 알림 한 건 — 누르면 개통장부 앱이 열린다. */
    static void notifyNow(final Context c, final String title, final String body) {
        final String t = (title == null || title.trim().isEmpty()) ? "새 개통 알림" : title.trim();
        final String b = body == null ? "" : body.trim();
        createChannel(c);
        try {
            Intent intent = new Intent(c, MainActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pending = PendingIntent.getActivity(c, 0, intent, flags);

            Notification.Builder nb;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nb = new Notification.Builder(c, CHANNEL_ID);
            } else {
                nb = new Notification.Builder(c);
                nb.setPriority(Notification.PRIORITY_HIGH);
                nb.setDefaults(Notification.DEFAULT_ALL);
            }
            nb.setSmallIcon(R.drawable.ic_stat_ledger)
                    .setContentTitle(t)
                    .setContentText(b)
                    .setStyle(new Notification.BigTextStyle().bigText(b))
                    .setWhen(System.currentTimeMillis())
                    .setShowWhen(true)
                    .setAutoCancel(true)
                    .setContentIntent(pending)
                    .setColor(0xFF0F4C81)
                    .setCategory(Notification.CATEGORY_MESSAGE);

            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                /* v2.1.1 — 앱을 다시 켜도 앞 알림을 덮지 않도록 실행 시각을 섞은 id */
                int id = 1000 + (notifySeq.incrementAndGet() % 900000);
                nm.notify(id, nb.build());
                prefs(c).edit().putLong("lastNotify", System.currentTimeMillis()).apply();
            }
        } catch (Exception ignored) {
        }
    }

    static void clearNotifications(Context c) {
        try {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancelAll();
            }
        } catch (Exception ignored) {
        }
    }

    // ─────────────────────────────────────────────── 백그라운드 확인 예약

    /**
     * 백그라운드 확인을 건다 — 절전(Doze) 중에도 깨는 알람(15분) + 보조 주기 작업.
     * 안드로이드가 알람을 지우더라도 다음 확인 때·부팅 때 다시 건다.
     */
    static void schedule(Context c) {
        try {
            JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js != null) {
                JobInfo job = new JobInfo.Builder(JOB_ID, new ComponentName(c, NotifyJobService.class))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setPeriodic(15 * 60 * 1000L)
                        .setPersisted(true)
                        .build();
                js.schedule(job);
            }
        } catch (Exception ignored) {
        }
        armAlarm(c);
    }

    /** 다음 확인 알람을 건다 (15분 뒤). 절전 중에도 울리는 방식으로 건다. */
    static void armAlarm(Context c) {
        if (c == null) {
            return;
        }
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am == null) {
                return;
            }
            long at = System.currentTimeMillis() + INTERVAL_MS;
            PendingIntent pi = alarmIntent(c);
            if (canScheduleExact(am)) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else {
                /* 정확한 알람 권한이 없어도 '잠자기 중에도 깨는' 알람으로 건다(몇 분 늦을 수 있음) */
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            }
            prefs(c).edit().putLong("nextAt", at).apply();
        } catch (Throwable ignored) {
        }
    }

    /** 알람이 깨운 즉시 확인 — 네트워크가 필요하니 한 번짜리 작업으로 넘긴다(절전 중에도 즉시 실행). */
    static void scheduleOnce(Context c) {
        try {
            JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js == null) {
                return;
            }
            JobInfo.Builder b = new JobInfo.Builder(JOB_ONCE, new ComponentName(c, NotifyJobService.class))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
            if (Build.VERSION.SDK_INT >= 31) {
                b.setExpedited(true);
            } else {
                b.setOverrideDeadline(30 * 1000L);
                b.setPriority(JobInfo.PRIORITY_HIGH);
            }
            js.schedule(b.build());
        } catch (Throwable ignored) {
        }
    }

    static boolean canScheduleExact(AlarmManager am) {
        if (am == null) {
            return false;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                return am.canScheduleExactAlarms();
            } catch (Throwable e) {
                return false;
            }
        }
        return true;
    }

    private static PendingIntent alarmIntent(Context c) {
        Intent intent = new Intent(c, NotifyTickReceiver.class);
        intent.setAction(ACTION_TICK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getBroadcast(c, ALARM_REQUEST, intent, flags);
    }

    static void cancel(Context c) {
        try {
            JobScheduler js = (JobScheduler) c.getSystemService(Context.JOB_SCHEDULER_SERVICE);
            if (js != null) {
                js.cancel(JOB_ID);
                js.cancel(JOB_ONCE);
            }
        } catch (Exception ignored) {
        }
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            if (am != null) {
                am.cancel(alarmIntent(c));
            }
            prefs(c).edit().remove("nextAt").apply();
        } catch (Throwable ignored) {
        }
    }

    // ─────────────────────────────────────── 진단 · 권한 안내 (v2.1.1)

    /** 마지막 확인 결과를 남겨 둔다 — 앱/웹에서 상태를 볼 수 있게 */
    static void noteCheck(Context c, boolean ok, String message) {
        try {
            prefs(c).edit()
                    .putLong("lastCheck", System.currentTimeMillis())
                    .putBoolean("lastOk", ok)
                    .putString("lastResult", message == null ? "" : message)
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    /** 알림·배터리·알람 상태를 한 줄 JSON 으로 (웹 진단용). */
    static String statusJson(Context c) {
        JSONObject o = new JSONObject();
        try {
            o.put("version", "2.1.1");
            o.put("enabled", enabled(c));
            o.put("url", url(c));
            o.put("deviceId", deviceId(c));
            o.put("device", deviceLabel(c));
            o.put("name", ownerName(c));
            o.put("notifications", canNotify(c));
            PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
            o.put("batteryUnrestricted", pm != null
                    && pm.isIgnoringBatteryOptimizations(c.getPackageName()));
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            o.put("exactAlarm", canScheduleExact(am));
            SharedPreferences p = prefs(c);
            o.put("nextAlarmAt", p.getLong("nextAt", 0L));
            o.put("lastCheck", p.getLong("lastCheck", 0L));
            o.put("lastOk", p.getBoolean("lastOk", false));
            o.put("lastResult", p.getString("lastResult", ""));
            o.put("lastNotify", p.getLong("lastNotify", 0L));
        } catch (Exception ignored) {
        }
        return o.toString();
    }

    /**
     * 배터리 최적화 예외를 한 번만 부탁한다.
     * 삼성 '잠자기/완전 잠자기'에 들어가면 알람까지 막혀 백그라운드 알림이 끊긴다.
     */
    static void requestBatteryExemptIfNeeded(final Activity activity) {
        if (activity == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return;
        }
        try {
            PowerManager pm = (PowerManager) activity.getSystemService(Context.POWER_SERVICE);
            if (pm != null && pm.isIgnoringBatteryOptimizations(activity.getPackageName())) {
                return;
            }
            if (prefs(activity).getBoolean("batteryAsked", false)) {
                return;
            }
            prefs(activity).edit().putBoolean("batteryAsked", true).apply();
            Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            intent.setData(Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(intent);
        } catch (Throwable e) {
            try {
                Intent intent = new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS);
                activity.startActivity(intent);
            } catch (Throwable ignored) {
            }
        }
    }

    /** 알림 설정 화면으로 이동(권한을 거부했을 때 안내). */
    static void openNotificationSettings(Context c) {
        try {
            Intent intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS);
            intent.putExtra(Settings.EXTRA_APP_PACKAGE, c.getPackageName());
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(intent);
        } catch (Throwable ignored) {
        }
    }

    // ─────────────────────────────────────────────── 수정일시(시간대) 도우미

    private static final int KST_OFFSET_MIN = 9 * 60;

    /**
     * 서버의 수정일시를 epoch ms 로 읽는다. 여러 형식을 모두 받는다.
     * <ul>
     *   <li>{@code 2026-11-27T02:05:00.000Z} (웹이 저장 — UTC)</li>
     *   <li>{@code 2026-11-27T11:05:00+09:00} (서버가 쓴 값 — 오프셋)</li>
     *   <li>{@code 2026-11-27T11:05:00} (시트 날짜 셀 — 오프셋 없음 = 한국 시각)</li>
     * </ul>
     *
     * @return epoch ms, 읽지 못하면 -1
     */
    static long parseStamp(String raw) {
        if (raw == null) {
            return -1L;
        }
        String s = raw.trim().replace(' ', 'T');
        if (s.length() < 16) {
            return -1L;
        }
        /* 소수점 이하 초(.000) 는 버린다 */
        int dot = s.indexOf('.');
        if (dot > 0) {
            int end = dot + 1;
            while (end < s.length() && Character.isDigit(s.charAt(end))) {
                end++;
            }
            s = s.substring(0, dot) + s.substring(end);
        }
        int y, mo, d, h, mi, sec = 0, offMin;
        try {
            y = Integer.parseInt(s.substring(0, 4));
            mo = Integer.parseInt(s.substring(5, 7));
            d = Integer.parseInt(s.substring(8, 10));
            h = Integer.parseInt(s.substring(11, 13));
            mi = Integer.parseInt(s.substring(14, 16));
            if (s.length() >= 19) {
                sec = Integer.parseInt(s.substring(17, 19));
            }
        } catch (Exception e) {
            return -1L;
        }
        if (s.length() > 19) {
            char c = s.charAt(19);
            if (c == 'Z' || c == 'z') {
                offMin = 0;
            } else if (c == '+' || c == '-') {
                String t = s.substring(20).replace(":", "").trim();   // 부호는 c 에 있으니 뺀다
                if (t.length() < 4) {
                    offMin = KST_OFFSET_MIN;
                } else {
                    try {
                        int hh = Integer.parseInt(t.substring(0, 2));
                        int mm = Integer.parseInt(t.substring(2, 4));
                        offMin = hh * 60 + mm;
                        if (c == '-') {
                            offMin = -offMin;
                        }
                    } catch (Exception e) {
                        offMin = KST_OFFSET_MIN;
                    }
                }
            } else {
                offMin = KST_OFFSET_MIN;
            }
        } else {
            offMin = KST_OFFSET_MIN;      // 오프셋 없는 값 = 한국 시각
        }
        Calendar cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"), Locale.US);
        cal.clear();
        cal.set(y, mo - 1, d, h, mi, sec);
        return cal.getTimeInMillis() - offMin * 60000L;
    }

    /** a 가 b 보다 최신인가 — 둘 다 읽히면 시각으로, 아니면 문자열로 비교. */
    static boolean isNewer(String a, String b) {
        long x = parseStamp(a);
        long y = parseStamp(b);
        if (x > 0L && y > 0L) {
            return x > y;
        }
        return String.valueOf(a).compareTo(String.valueOf(b)) > 0;
    }
}
