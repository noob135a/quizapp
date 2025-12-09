package com.example.quizapp.multiplayer;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/**
 * Надёжная обёртка поверх RawConnection.
 * - Добавляет seq к исходящим сообщениям
 * - Требует ACK (типа сообщения "ACK" с полем ackTo)
 * - Повторная отправка сообщений без ACK (maxRetries)
 * - При переподключении повторно высылает непотверждённые сообщения
 */
public class ReliableMultiplayerConnection {
    private static final String TAG = "ReliableConn";
    private final RawConnection raw;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private long nextSeq = 1;
    private final Map<Long, Pending> pending = new HashMap<>();
    private final int resendIntervalMs = 1500;
    private final int maxRetries = 6;

    private OnReliableMessageListener listener;
    private RawConnection.OnConnectionStateListener connStateListener;

    public ReliableMultiplayerConnection(RawConnection raw) {
        this.raw = raw;

        raw.setOnMessageListener(this::onRawMessage);
        connStateListener = new RawConnection.OnConnectionStateListener() {
            @Override
            public void onConnected() {
                Log.i(TAG, "raw connected, re-sending pending messages");
                resendAllPending();
            }

            @Override
            public void onDisconnected() {
                Log.i(TAG, "raw disconnected");
            }
        };
        raw.setOnConnectionStateListener(connStateListener);
    }

    public interface OnReliableMessageListener {
        void onMessage(MultiplayerMessage message);
    }

    public void setOnReliableMessageListener(OnReliableMessageListener l) {
        this.listener = l;
    }

    // отправляем сообщение с seq и отслеживаем ACK
    public void sendWithReliability(MultiplayerMessage m) {
        long seq = nextSeq++;
        m.seq = seq;
        String json = m.toJsonString();
        Pending p = new Pending(seq, json);
        synchronized (pending) {
            pending.put(seq, p);
        }
        raw.send(json);
        scheduleResend(seq);
    }

    // отправляем без требований к ACK (например для ACK'ов сами)
    public void sendRaw(String json) {
        raw.send(json);
    }

    private void onRawMessage(String json) {
        MultiplayerMessage m = MultiplayerMessage.fromJson(json);
        // Если это ACK на наши seq — убираем pending
        if (m.ackTo >= 0) {
            long ack = m.ackTo;
            synchronized (pending) {
                if (pending.containsKey(ack)) {
                    pending.remove(ack);
                }
            }
            return;
        }

        // При получение любого сообщения — отправляем ACK обратно
        if (m.seq >= 0) {
            MultiplayerMessage ack = new MultiplayerMessage("ACK");
            ack.ackTo = m.seq;
            raw.send(ack.toJsonString());
        }

        if (listener != null) listener.onMessage(m);
    }

    private void scheduleResend(long seq) {
        handler.postDelayed(() -> {
            Pending p;
            synchronized (pending) {
                p = pending.get(seq);
            }
            if (p == null) return; // уже подтвержден
            if (p.retries >= maxRetries) {
                Log.w(TAG, "message " + seq + " reached max retries, giving up");
                synchronized (pending) { pending.remove(seq); }
                return;
            }
            p.retries++;
            Log.i(TAG, "resending seq=" + seq + " try=" + p.retries);
            raw.send(p.json);
            // планируем следующую попытку
            scheduleResend(seq);
        }, resendIntervalMs);
    }

    private void resendAllPending() {
        synchronized (pending) {
            Iterator<Map.Entry<Long, Pending>> it = pending.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<Long, Pending> e = it.next();
                Pending p = e.getValue();
                raw.send(p.json);
            }
        }
    }

    public void close() {
        handler.removeCallbacksAndMessages(null);
    }

    private static class Pending {
        long seq;
        String json;
        int retries = 0;
        Pending(long seq, String json) { this.seq = seq; this.json = json; }
    }
}