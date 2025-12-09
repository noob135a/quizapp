package com.example.quizapp.persistence;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

/**
 * Простое хранение состояния игры в SharedPreferences.
 */
public class PersistenceManager {
    private static final String PREFS = "quizapp_prefs";
    private static final String KEY_QPP = "qpp";
    private static final String KEY_HOST_ANS = "host_ans";
    private static final String KEY_CLIENT_ANS = "client_ans";
    private static final String KEY_HOST_SCORE = "host_score";
    private static final String KEY_CLIENT_SCORE = "client_score";
    private static final String KEY_CURRENT_TURN = "current_turn";

    private final SharedPreferences prefs;

    public static class GameState {
        public int questionsPerPlayer;
        public int hostAnswered;
        public int clientAnswered;
        public int hostScore;
        public int clientScore;
        public String currentTurn;
    }

    public PersistenceManager(Context ctx) {
        prefs = ctx.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public void saveGameState(int qpp, int hostAnswered, int clientAnswered, int hostScore, int clientScore, String currentTurn) {
        prefs.edit()
                .putInt(KEY_QPP, qpp)
                .putInt(KEY_HOST_ANS, hostAnswered)
                .putInt(KEY_CLIENT_ANS, clientAnswered)
                .putInt(KEY_HOST_SCORE, hostScore)
                .putInt(KEY_CLIENT_SCORE, clientScore)
                .putString(KEY_CURRENT_TURN, currentTurn == null ? "" : currentTurn)
                .apply();
    }

    @Nullable
    public GameState loadGameState() {
        if (!prefs.contains(KEY_QPP)) return null;
        GameState s = new GameState();
        s.questionsPerPlayer = prefs.getInt(KEY_QPP, 5);
        s.hostAnswered = prefs.getInt(KEY_HOST_ANS, 0);
        s.clientAnswered = prefs.getInt(KEY_CLIENT_ANS, 0);
        s.hostScore = prefs.getInt(KEY_HOST_SCORE, 0);
        s.clientScore = prefs.getInt(KEY_CLIENT_SCORE, 0);
        s.currentTurn = prefs.getString(KEY_CURRENT_TURN, "");
        return s;
    }

    public void clearGameState() {
        prefs.edit()
                .remove(KEY_QPP)
                .remove(KEY_HOST_ANS)
                .remove(KEY_CLIENT_ANS)
                .remove(KEY_HOST_SCORE)
                .remove(KEY_CLIENT_SCORE)
                .remove(KEY_CURRENT_TURN)
                .apply();
    }
}