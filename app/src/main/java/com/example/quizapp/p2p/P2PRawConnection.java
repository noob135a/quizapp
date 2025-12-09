package com.example.quizapp.p2p;

import android.content.Context;
import android.util.Log;

import com.example.quizapp.multiplayer.RawConnection;

import java.io.Serializable;

/**
 * Адаптер RawConnection поверх вашего P2PManager.
 * - отправляет String через manager.sendMessage(message)
 * - получает входящие Serializable через P2PManager и:
 *     * если это String -> пересылает в reliable-слой (messageListener)
 *     * если это GameDataModel -> вызывает gameDataListener (переходная совместимость со старым кодом)
 *     * иначе -> пересылает toString() в messageListener
 *
 * Добавлено:
 * - интерфейс GameDataListener для проброса GameDataModel в GameActivity (START_GAME, ANSWER_SUBMITTED и т.д.)
 */
public class P2PRawConnection implements RawConnection, P2PManager.ConnectionListener {
    private static final String TAG = "P2PRawConnection";
    private final P2PManager manager;
    private final Context ctx;

    private RawConnection.OnMessageListener messageListener;
    private RawConnection.OnConnectionStateListener stateListener;
    private GameDataListener gameDataListener;
    private boolean connected = false;

    public P2PRawConnection(P2PManager manager, Context ctx) {
        this.manager = manager;
        this.ctx = ctx;
        // Регистрируемся как слушатель P2PManager (менеджер должен вызывать наши колбэки)
        manager.initialize(ctx, this);
    }

    @Override
    public void send(String message) {
        try {
            manager.sendMessage(message);
        } catch (Exception e) {
            Log.w(TAG, "Failed to send raw message", e);
        }
    }

    @Override
    public void setOnMessageListener(OnMessageListener listener) {
        this.messageListener = listener;
    }

    @Override
    public void setOnConnectionStateListener(OnConnectionStateListener listener) {
        this.stateListener = listener;
    }

    @Override
    public boolean isConnected() {
        return connected;
    }

    /**
     * Доп. API: слушатель для GameDataModel объектов (START_GAME / ANSWER_SUBMITTED / ...)
     * GameActivity регистрирует этот слушатель, чтобы получать старые модели напрямую.
     */
    public interface GameDataListener {
        void onGameDataReceived(GameDataModel model);
    }

    public void setOnGameDataListener(GameDataListener listener) {
        this.gameDataListener = listener;
    }

    // P2PManager.ConnectionListener callbacks

    @Override
    public void onDataReceived(Serializable data) {
        // Если пришёл String, пересылаем в reliable-слой
        if (data instanceof String) {
            if (messageListener != null) messageListener.onMessage((String) data);
            return;
        }

        // Если пришёл GameDataModel (старый формат), пробрасываем к GameActivity через gameDataListener
        if (data instanceof GameDataModel) {
            GameDataModel g = (GameDataModel) data;
            if (gameDataListener != null) {
                try {
                    gameDataListener.onGameDataReceived(g);
                } catch (Exception e) {
                    Log.w(TAG, "gameDataListener failed", e);
                }
            } else {
                // fallback — отправим маркер в raw message listener
                if (messageListener != null) messageListener.onMessage("GAMEDATA:" + g.type.name());
            }
            return;
        }

        // Фоллбек: пересылаем toString() в raw listener
        if (messageListener != null) messageListener.onMessage(String.valueOf(data));
    }

    @Override
    public void onConnected(String deviceName, ConnectionType type) {
        connected = true;
        if (stateListener != null) stateListener.onConnected();
    }

    @Override
    public void onConnectionFailed(String message) {
        connected = false;
        if (stateListener != null) stateListener.onDisconnected();
    }

    @Override
    public void onDisconnected(String reason) {
        connected = false;
        if (stateListener != null) stateListener.onDisconnected();
    }

    @Override public void onDeviceFound(String deviceName, String deviceAddress) {}
    @Override public void onDeviceLost(String deviceAddress) {}

    public void close() {
        // Не вызываем manager.cleanup() здесь — вызывайте P2PConnectionSingleton.getInstance().clear() когда нужно
    }
}