package com.example.quizapp.multiplayer;

import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.example.quizapp.persistence.PersistenceManager;

import org.json.JSONException;

/**
 * Контроллер ходов + синхронизация состояния.
 * - использует ReliableMultiplayerConnection для отправки сообщений с seq/ACK
 * - при подключении/переподключении отправляет STATE_SYNC для восстановления прогресса
 * - сохраняет состояние в PersistenceManager и умеет восстановиться после разрыва
 */
public class GameMultiplayerController {
    private static final String TAG = "GameMultiController";

    public interface GameUIListener {
        void onYourTurn();
        void onWaitingTurn();
        void onScoresUpdated(int hostScore, int clientScore);
        void onGameOver(int hostScore, int clientScore);
    }

    private final ReliableMultiplayerConnection reliable;
    private final GameUIListener ui;
    private final boolean isHost;
    private final PersistenceManager persistence;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private int questionsPerPlayer = 5;
    private int hostAnswered = 0;
    private int clientAnswered = 0;
    private int hostScore = 0;
    private int clientScore = 0;
    private String currentTurn = ""; // "host" or "client"

    public GameMultiplayerController(ReliableMultiplayerConnection reliable, GameUIListener ui, boolean isHost, PersistenceManager persistence) {
        this.reliable = reliable;
        this.ui = ui;
        this.isHost = isHost;
        this.persistence = persistence;

        // восстановление состояния из persistence, если есть
        loadState();

        reliable.setOnReliableMessageListener(this::onReliableMessage);
    }

    // Начать игру (если хост — инициализирует)
    public void startGame() {
        if (isHost) {
            if (currentTurn == null || currentTurn.isEmpty()) {
                currentTurn = "host";
            }
            // Хост посылает INIT_GAME с questionsPerPlayer и тек. состоянием
            MultiplayerMessage init = new MultiplayerMessage("INIT_GAME");
            try {
                init.payload.put("questionsPerPlayer", questionsPerPlayer);
                init.payload.put("hostAnswered", hostAnswered);
                init.payload.put("clientAnswered", clientAnswered);
                init.payload.put("hostScore", hostScore);
                init.payload.put("clientScore", clientScore);
                init.payload.put("currentTurn", currentTurn);
            } catch (JSONException e) { e.printStackTrace(); }
            reliable.sendWithReliability(init);
            sendTurnChange(currentTurn);
            dispatchTurnToUI();
            saveState();
        } else {
            // клиент ждёт INIT_GAME/STATE_SYNC
            ui.onWaitingTurn();
        }
    }

    private void sendTurnChange(String who) {
        MultiplayerMessage m = new MultiplayerMessage("TURN");
        try { m.payload.put("current", who); } catch (JSONException ignored) {}
        reliable.sendWithReliability(m);
        saveState();
    }

    public void onLocalAnswer(boolean isCorrect) {
        if (!(isLocalTurn())) {
            Log.w(TAG, "not local turn");
            return;
        }
        if (isHost && currentTurn.equals("host")) {
            hostAnswered++;
            if (isCorrect) hostScore++;
        } else if (!isHost && currentTurn.equals("client")) {
            clientAnswered++;
            if (isCorrect) clientScore++;
        }

        // отправляем ANSWER с обновлёнными счетами
        MultiplayerMessage ans = new MultiplayerMessage("ANSWER");
        try {
            ans.payload.put("from", isHost ? "host" : "client");
            ans.payload.put("correct", isCorrect);
            ans.payload.put("hostScore", hostScore);
            ans.payload.put("clientScore", clientScore);
            ans.payload.put("hostAnswered", hostAnswered);
            ans.payload.put("clientAnswered", clientAnswered);
        } catch (JSONException e) { e.printStackTrace(); }
        reliable.sendWithReliability(ans);

        // передаём ход другому
        currentTurn = isHost ? "client" : "host";
        sendTurnChange(currentTurn);
        dispatchTurnToUI();

        saveState();
        checkGameOverAndMaybeFinish();
    }

    private boolean isLocalTurn() {
        return (isHost && "host".equals(currentTurn)) || (!isHost && "client".equals(currentTurn));
    }

    private void onReliableMessage(MultiplayerMessage m) {
        Log.d(TAG, "received reliable type=" + m.type + " seq=" + m.seq);
        switch (m.type) {
            case "INIT_GAME":
            case "STATE_SYNC":
                // принять и синхронизировать состояние
                int qpp = m.payload.optInt("questionsPerPlayer", questionsPerPlayer);
                questionsPerPlayer = qpp;
                hostAnswered = m.payload.optInt("hostAnswered", hostAnswered);
                clientAnswered = m.payload.optInt("clientAnswered", clientAnswered);
                hostScore = m.payload.optInt("hostScore", hostScore);
                clientScore = m.payload.optInt("clientScore", clientScore);
                currentTurn = m.payload.optString("currentTurn", currentTurn);
                mainHandler.post(this::dispatchTurnToUI);
                mainHandler.post(() -> ui.onScoresUpdated(hostScore, clientScore));
                saveState();
                break;
            case "TURN":
                currentTurn = m.payload.optString("current", currentTurn);
                mainHandler.post(this::dispatchTurnToUI);
                saveState();
                break;
            case "ANSWER":
                hostScore = m.payload.optInt("hostScore", hostScore);
                clientScore = m.payload.optInt("clientScore", clientScore);
                hostAnswered = m.payload.optInt("hostAnswered", hostAnswered);
                clientAnswered = m.payload.optInt("clientAnswered", clientAnswered);
                mainHandler.post(() -> ui.onScoresUpdated(hostScore, clientScore));
                saveState();
                break;
            case "GAME_OVER":
                hostScore = m.payload.optInt("hostScore", hostScore);
                clientScore = m.payload.optInt("clientScore", clientScore);
                mainHandler.post(() -> ui.onGameOver(hostScore, clientScore));
                break;
            case "ACK":
                // обработка ACK делает ReliableMultiplayerConnection
                break;
            default:
                Log.w(TAG, "unknown type: " + m.type);
        }
    }

    private void dispatchTurnToUI() {
        if (isLocalTurn()) ui.onYourTurn();
        else ui.onWaitingTurn();
    }

    private void checkGameOverAndMaybeFinish() {
        if (hostAnswered >= questionsPerPlayer && clientAnswered >= questionsPerPlayer) {
            MultiplayerMessage m = new MultiplayerMessage("GAME_OVER");
            try {
                m.payload.put("hostScore", hostScore);
                m.payload.put("clientScore", clientScore);
            } catch (JSONException e) { e.printStackTrace(); }
            reliable.sendWithReliability(m);
            mainHandler.post(() -> ui.onGameOver(hostScore, clientScore));
            persistence.clearGameState();
        }
    }

    public void saveState() {
        persistence.saveGameState(questionsPerPlayer, hostAnswered, clientAnswered, hostScore, clientScore, currentTurn);
    }

    public void loadState() {
        PersistenceManager.GameState s = persistence.loadGameState();
        if (s != null) {
            this.questionsPerPlayer = s.questionsPerPlayer;
            this.hostAnswered = s.hostAnswered;
            this.clientAnswered = s.clientAnswered;
            this.hostScore = s.hostScore;
            this.clientScore = s.clientScore;
            this.currentTurn = s.currentTurn;
        }
    }

    // форсирование синхронизации состояния (например при переподключении хост отправляет STATE_SYNC)
    public void sendStateSync() {
        MultiplayerMessage m = new MultiplayerMessage("STATE_SYNC");
        try {
            m.payload.put("questionsPerPlayer", questionsPerPlayer);
            m.payload.put("hostAnswered", hostAnswered);
            m.payload.put("clientAnswered", clientAnswered);
            m.payload.put("hostScore", hostScore);
            m.payload.put("clientScore", clientScore);
            m.payload.put("currentTurn", currentTurn);
        } catch (JSONException e) { e.printStackTrace(); }
        reliable.sendWithReliability(m);
    }

    // Позволяет форсировать завершение игры извне (например при дисконнекте)
    public void forceGameOver() {
        MultiplayerMessage m = new MultiplayerMessage("GAME_OVER");
        try {
            m.payload.put("hostScore", hostScore);
            m.payload.put("clientScore", clientScore);
        } catch (JSONException e) { e.printStackTrace(); }
        reliable.sendWithReliability(m);
        mainHandler.post(() -> ui.onGameOver(hostScore, clientScore));
        persistence.clearGameState();
    }
}