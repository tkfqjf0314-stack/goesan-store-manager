package com.ktgoesan.ledger;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * v2.1.1 — 15분마다 깨우는 알람을 받는 리시버.
 *
 * <p>절전(Doze) 중에도 울리는 알람({@code setAndAllowWhileIdle})이 이 리시버를 깨우면</p>
 * <ol>
 *   <li><b>먼저 다음 알람을 다시 건다</b> — 확인 도중 앱이 정리돼도 주기가 끊기지 않는다.</li>
 *   <li>네트워크 확인은 한 번짜리 작업({@link NotifyStore#scheduleOnce(Context)})으로 넘긴다 —
 *       리시버가 10초 안에 끝나야 하는 제한을 피하고, 절전 중에도 즉시 실행된다.</li>
 * </ol>
 */
public class NotifyTickReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            if (context == null) {
                return;
            }
            Context c = context.getApplicationContext();
            if (!NotifyStore.enabled(c)) {
                return;          // 관리자 알림을 끈 기기 — 아무 것도 하지 않는다
            }
            NotifyStore.armAlarm(c);       // 다음 알람 먼저
            NotifyStore.createChannel(c);
            NotifyStore.scheduleOnce(c);   // 지금 확인
        } catch (Throwable ignored) {
            // 리시버에서 예외가 나도 시스템이 앱을 죽이지 않게 조용히 넘긴다.
        }
    }
}
