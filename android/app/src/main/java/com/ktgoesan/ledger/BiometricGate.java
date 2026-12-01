package com.ktgoesan.ledger;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.hardware.fingerprint.FingerprintManager;
import android.os.Build;
import android.os.CancellationSignal;
import android.provider.Settings;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;

/**
 * v2.1.2 — 관리자 모드 지문(생체인증) 다리.
 *
 * <p><b>기본값은 꺼짐</b>이다. 새로 설치한 폰(직원 폰 포함)에서는 관리자 지문 버튼이 뜨지 않고
 * 관리자 PIN 입력창만 뜬다. 사장님이 <b>관리자 PIN 으로 들어간 뒤</b> 관리자 메뉴에서
 * "이 기기에서 지문으로 관리자 열기"를 켜고, 그 자리에서 지문을 한 번 확인해야만
 * 이 기기(앱 내부 SharedPreferences)에만 켜진다. 직원은 관리자 PIN 을 모르므로
 * 자기 폰에서 이 스위치를 켤 수 없고, 따라서 직원 폰에서는 지문으로 관리자 모드를 열 수 없다.</p>
 *
 * <p>등록은 이 기기에 묶인다 — 등록할 때의 ANDROID_ID 를 함께 적어 두고, 앱 데이터가 다른 폰으로
 * 옮겨졌거나 값이 달라지면 자동으로 꺼진다. 앱 데이터를 지우면(기기 초기화) 등록도 함께 사라진다.</p>
 */
final class BiometricGate {

    /** 등록 상태를 담는 앱 내부 저장소 (앱 데이터 삭제 시 함께 사라진다) */
    static final String PREFS = "kt_admin_biometric_v1";
    private static final String K_ENABLED = "admin_enabled";
    private static final String K_DEVICE = "device_key";
    private static final String K_ANDROID_ID = "android_id";
    private static final String K_ENABLED_AT = "enabled_at";
    private static final String K_ENABLED_BY = "enabled_by";

    /** 결과 코드 — 웹에는 글자로 바꿔서 돌려준다(bioResult) */
    static final int RESULT_OK = 0;
    static final int RESULT_CANCEL = 1;
    static final int RESULT_FAIL = 2;
    static final int RESULT_LOCKOUT = 3;
    static final int RESULT_NONE = 4;
    static final int RESULT_UNAVAILABLE = 5;
    static final int RESULT_OFF = 6;

    interface Result {
        void onResult(int code);
    }

    private BiometricGate() {
    }

    static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** 이 기기를 구분하는 키 — 등록할 때 만들어 두고 웹에는 표시용으로만 알려 준다. */
    static String deviceKey(Context c) {
        SharedPreferences p = prefs(c);
        String k = p.getString(K_DEVICE, "");
        if (k == null || k.isEmpty()) {
            k = UUID.randomUUID().toString().replace("-", "");
            if (k.length() > 12) k = k.substring(0, 12);
            p.edit().putString(K_DEVICE, k).apply();
        }
        return k;
    }

    private static String androidId(Context c) {
        try {
            String s = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ANDROID_ID);
            return s == null ? "" : s;
        } catch (Throwable e) {
            return "";
        }
    }

    /** 이 폰에 지문(생체인증)이 등록돼 있고 지금 쓸 수 있는가 — 안드로이드 7.0~ */
    static boolean hardwareReady(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                BiometricManager bm = c.getSystemService(BiometricManager.class);
                return bm != null && bm.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS;
            }
            if (Build.VERSION.SDK_INT >= 23) {
                FingerprintManager fm = c.getSystemService(FingerprintManager.class);
                return fm != null && fm.isHardwareDetected() && fm.hasEnrolledFingerprints();
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** 이 기기에 지문 관리자 열기가 켜져 있는가 (기기가 바뀌었으면 자동으로 끈다) */
    static boolean enabled(Context c) {
        SharedPreferences p = prefs(c);
        if (!p.getBoolean(K_ENABLED, false)) return false;
        String bound = p.getString(K_ANDROID_ID, "");
        String now = androidId(c);
        if (!bound.isEmpty() && !now.isEmpty() && !bound.equals(now)) {
            p.edit().putBoolean(K_ENABLED, false).apply();
            return false;
        }
        return true;
    }

    /** 지문 확인까지 통과한 뒤에만 부른다 — 이 기기에 등록 */
    static void markEnabled(Context c, String adminName) {
        prefs(c).edit()
                .putBoolean(K_ENABLED, true)
                .putString(K_ANDROID_ID, androidId(c))
                .putString(K_ENABLED_AT, new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA).format(new Date()))
                .putString(K_ENABLED_BY, adminName == null ? "" : adminName)
                .apply();
        deviceKey(c);
    }

    /** 등록 해제 — 관리자 메뉴에서 언제든 끌 수 있다 */
    static void disable(Context c) {
        prefs(c).edit()
                .putBoolean(K_ENABLED, false)
                .remove(K_ANDROID_ID)
                .remove(K_ENABLED_AT)
                .remove(K_ENABLED_BY)
                .apply();
    }

    static String enabledAt(Context c) {
        return prefs(c).getString(K_ENABLED_AT, "");
    }

    static String enabledBy(Context c) {
        return prefs(c).getString(K_ENABLED_BY, "");
    }

    /** 웹이 버튼을 띄울지 정할 때 쓰는 한 줄 JSON */
    static String stateJson(Context c) {
        boolean hw = hardwareReady(c);
        boolean on = enabled(c);
        String reason;
        if (on) reason = "on";
        else if (!hw) reason = hardwareReadyRaw(c) ? "no_enroll" : "no_hardware";
        else reason = "off";
        return "{"
                + "\"available\":" + hw
                + ",\"enabled\":" + on
                + ",\"reason\":\"" + reason + "\""
                + ",\"deviceKey\":\"" + deviceKey(c) + "\""
                + ",\"enabledAt\":\"" + esc(enabledAt(c)) + "\""
                + ",\"enabledBy\":\"" + esc(enabledBy(c)) + "\""
                + "}";
    }

    /** 하드웨어는 있는데 지문이 등록돼 있지 않은 경우를 구분하려고 한 번 더 본다 */
    private static boolean hardwareReadyRaw(Context c) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                BiometricManager bm = c.getSystemService(BiometricManager.class);
                if (bm == null) return false;
                int r = bm.canAuthenticate();
                return r == BiometricManager.BIOMETRIC_SUCCESS
                        || r == BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED;
            }
            if (Build.VERSION.SDK_INT >= 23) {
                FingerprintManager fm = c.getSystemService(FingerprintManager.class);
                return fm != null && fm.isHardwareDetected();
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    // ────────────────────────────────────────────────── 지문 창 띄우기

    /**
     * 지문 확인 창을 띄운다. 화면이 있는 액티비티에서만 부른다.
     * 결과는 {@link Result} 로 한 번만 돌아온다(성공·취소·실패·잠금).
     */
    static void prompt(Activity act, String title, String subtitle, String negative, Result cb) {
        if (act == null || act.isFinishing()) {
            cb.onResult(RESULT_UNAVAILABLE);
            return;
        }
        if (!hardwareReady(act)) {
            cb.onResult(hardwareReadyRaw(act) ? RESULT_NONE : RESULT_UNAVAILABLE);
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= 28) {
                promptModern(act, title, subtitle, negative, cb);
            } else {
                promptLegacy(act, cb);
            }
        } catch (Throwable e) {
            cb.onResult(RESULT_FAIL);
        }
    }

    private static void promptModern(final Activity act, String title, String subtitle,
                                     String negative, final Result cb) {
        BiometricPrompt.Builder builder = new BiometricPrompt.Builder(act)
                .setTitle(title == null ? "관리자 지문" : title);
        if (subtitle != null && !subtitle.isEmpty()) builder.setSubtitle(subtitle);
        builder.setNegativeButton(negative == null ? "취소" : negative, act.getMainExecutor(),
                (dialog, which) -> cb.onResult(RESULT_CANCEL));

        CancellationSignal signal = new CancellationSignal();
        BiometricPrompt prompt = builder.build();
        prompt.authenticate(signal, act.getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
            @Override
            public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                cb.onResult(RESULT_OK);
            }

            @Override
            public void onAuthenticationError(int errorCode, CharSequence errString) {
                cb.onResult(mapError(errorCode));
            }

            @Override
            public void onAuthenticationFailed() {
                /* 한 번 틀린 것 — 창은 그대로 두고 다시 시도하게 한다 */
            }
        });
    }

    private static int mapError(int code) {
        switch (code) {
            case 5:   // ERROR_CANCELED
            case 10:  // ERROR_USER_CANCELED
            case 13:  // ERROR_NEGATIVE_BUTTON
            case 14:  // ERROR_NO_DEVICE_CREDENTIAL
                return RESULT_CANCEL;
            case 7:   // ERROR_LOCKOUT
            case 9:   // ERROR_LOCKOUT_PERMANENT
                return RESULT_LOCKOUT;
            case 11:  // ERROR_NO_BIOMETRICS
                return RESULT_NONE;
            case 1:   // ERROR_HW_UNAVAILABLE
            case 12:  // ERROR_HW_NOT_PRESENT
                return RESULT_UNAVAILABLE;
            default:
                return RESULT_FAIL;
        }
    }

    @SuppressWarnings("deprecation")
    private static void promptLegacy(Activity act, final Result cb) {
        FingerprintManager fm = (FingerprintManager) act.getSystemService(Context.FINGERPRINT_SERVICE);
        if (fm == null) {
            cb.onResult(RESULT_UNAVAILABLE);
            return;
        }
        CancellationSignal signal = new CancellationSignal();
        fm.authenticate(null, signal, 0, new FingerprintManager.AuthenticationCallback() {
            @Override
            public void onAuthenticationSucceeded(FingerprintManager.AuthenticationResult result) {
                cb.onResult(RESULT_OK);
            }

            @Override
            public void onAuthenticationError(int errorCode, CharSequence errString) {
                if (errorCode == FingerprintManager.FINGERPRINT_ERROR_CANCELED
                        || errorCode == 10) {   // FINGERPRINT_ERROR_USER_CANCELED (API 26+)
                    cb.onResult(RESULT_CANCEL);
                } else if (errorCode == FingerprintManager.FINGERPRINT_ERROR_LOCKOUT) {
                    cb.onResult(RESULT_LOCKOUT);
                } else {
                    cb.onResult(RESULT_FAIL);
                }
            }
        }, null);
    }

    /** 결과 코드 → 웹에 돌려줄 글자 */
    static String codeText(int code) {
        switch (code) {
            case RESULT_OK: return "ok";
            case RESULT_CANCEL: return "cancel";
            case RESULT_LOCKOUT: return "lockout";
            case RESULT_NONE: return "none";
            case RESULT_UNAVAILABLE: return "unavailable";
            case RESULT_OFF: return "off";
            default: return "fail";
        }
    }
}
