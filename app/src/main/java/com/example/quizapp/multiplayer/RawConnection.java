package com.example.quizapp.multiplayer;

/**
 * Интерфейс низкоуровневого соединения — адаптируйте под вашу реализацию P2P.
 * Ваш P2P слой должен уметь:
 *  - отправлять строку (JSON)
 *  - уведомлять слушателя о входящей строке
 *  - уведомлять о состоянии соединения (connected/disconnected)
 */
public interface RawConnection {
    void send(String message);
    void setOnMessageListener(OnMessageListener listener);
    void setOnConnectionStateListener(OnConnectionStateListener listener);
    boolean isConnected();

    interface OnMessageListener {
        void onMessage(String message);
    }

    interface OnConnectionStateListener {
        void onConnected();
        void onDisconnected();
    }
}