package com.ktgoesan.ledger;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * v2.1.1 — 폰을 껐다 켜거나(BOOT_COMPLETED) 앱을 업데이트하면(MY_PACKAGE_REPLACED),
 * 기기 시간·시간대가 바뀌면(TIME_SET·TIMEZONE_CHANGED) 백그라운드 확인 알람을 다시 건다.
 *
 * <p>안드로이드는 부팅·업데이트 때 걸어 둔 알람을 지운다. JobScheduler 의 {@code setPersisted} 는
 * 주기 작업만 복구해 주고 알람은 복구하지 않으므로, 이 리시버가 둘 다 다시 건다.</p>
 */
public class NotifyBootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            if (context == null) {
                return;
            }
            Context c = context.getApplicationContext();
            if (!NotifyStore.enabled(c)) {
                return;
            }
            NotifyStore.createChannel(c);
            NotifyStore.schedule(c);       // 주기 작업 + 다음 알람
            NotifyStore.scheduleOnce(c);   // 꺼져 있던 동안 쌓인 건을 바로 확인
        } catch (Throwable ignored) {
        }
    }
}
