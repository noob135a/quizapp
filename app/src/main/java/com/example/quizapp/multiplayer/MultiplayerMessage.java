package com.example.quizapp.multiplayer;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Формат JSON сообщений:
 * {
 *   "type":"INIT_GAME"|"TURN"|"ANSWER"|"GAME_OVER"|"ACK"|"STATE_SYNC",
 *   "seq": 123,             // seq номера для надёжности (опционально)
 *   "ackTo": 122,           // ACK на seq (опционально)
 *   "payload": { ... }
 * }
 */
public class MultiplayerMessage {
    public String type;
    public long seq = -1;
    public long ackTo = -1;
    public JSONObject payload;

    public MultiplayerMessage(String type) {
        this.type = type;
        this.payload = new JSONObject();
    }

    public MultiplayerMessage(String type, JSONObject payload) {
        this.type = type;
        this.payload = payload != null ? payload : new JSONObject();
    }

    public String toJsonString() {
        try {
            JSONObject root = new JSONObject();
            root.put("type", type);
            if (seq >= 0) root.put("seq", seq);
            if (ackTo >= 0) root.put("ackTo", ackTo);
            root.put("payload", payload);
            return root.toString();
        } catch (JSONException e) {
            e.printStackTrace();
            return "{}";
        }
    }

    public static MultiplayerMessage fromJson(String json) {
        try {
            JSONObject root = new JSONObject(json);
            String type = root.optString("type", "");
            MultiplayerMessage m = new MultiplayerMessage(type);
            m.seq = root.has("seq") ? root.optLong("seq", -1) : -1;
            m.ackTo = root.has("ackTo") ? root.optLong("ackTo", -1) : -1;
            m.payload = root.optJSONObject("payload");
            if (m.payload == null) m.payload = new JSONObject();
            return m;
        } catch (JSONException e) {
            e.printStackTrace();
            return new MultiplayerMessage("INVALID");
        }
    }
}