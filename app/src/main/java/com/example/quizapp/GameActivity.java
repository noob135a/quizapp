package com.example.quizapp;

import android.content.Intent;
import android.database.Cursor;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.animation.AlphaAnimation;
import android.view.animation.Animation;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.example.quizapp.p2p.ConnectionType;
import com.example.quizapp.p2p.EmoteAction;
import com.example.quizapp.p2p.GameDataModel;
import com.example.quizapp.p2p.P2PConnectionSingleton;
import com.example.quizapp.p2p.P2PManager;
import com.example.quizapp.p2p.PlayerAnswer;
import com.example.quizapp.persistence.PersistenceManager;
import com.example.quizapp.multiplayer.GameMultiplayerController;
import com.example.quizapp.p2p.P2PRawConnection;
import com.example.quizapp.multiplayer.ReliableMultiplayerConnection;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * GameActivity — интегрирована с надёжным мультиплеером, но также сохраняет совместимость
 * с оригинальными обменами GameDataModel (START_GAME/ANSWER_SUBMITTED/EMOTE_USED/GAME_OVER),
 * чтобы клиент получал список вопросов от хоста.
 */
public class GameActivity extends AppCompatActivity {
    private static final String TAG = "GameActivity";
    private static final int TOTAL_QUESTIONS = 5;
    private static final long TIMER_DURATION_MS = 15000;

    // UI
    private TextView tvQuestion, tvTimer, tvPlayerName, tvOpponentName;
    private TextView tvPlayerStats, tvOpponentStats;
    private Button[] answerButtons = new Button[4];
    private LinearLayout llPlayerIndicators, llOpponentIndicators;
    private View vWaitingScreen, vGameContent;
    private VideoView vvEmoteDisplay, vvOpponentEmoteDisplay, vvWaitingScreen;

    // P2P and reliable stack
    private P2PManager p2pManager;
    private boolean isPvpMode;
    private String localPlayerName;
    private String opponentName = "Противник";
    private boolean isMyTurn = false;
    private boolean amHost = false;

    // Game state
    private int currentQuestionIndex = 0;
    private int localPlayerScore = 0;
    private int opponentScore = 0;
    private boolean hostAnsweredCurrent = false;
    private boolean clientAnsweredCurrent = false;
    private List<Question> currentQuestions = new ArrayList<>();
    private CountDownTimer gameTimer;
    private boolean gameInProgress = false;

    // owned emotes
    private Set<String> ownedEmotes = new HashSet<>();

    // Reliable components
    private P2PRawConnection rawConnection;
    private ReliableMultiplayerConnection reliableConnection;
    private GameMultiplayerController gameController;
    private PersistenceManager persistence;

    private static class Question implements Serializable {
        private static final long serialVersionUID = 1L;
        public int id;
        public String question;
        public String[] options;
        public int answerNum; // 1-4
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_game);

        isPvpMode = getIntent().getBooleanExtra("IS_PVP_MODE", false);

        initializeUI();
        loadLocalPlayerInfo();

        String intentOpponent = getIntent().getStringExtra("OPPONENT_NAME");
        if (intentOpponent != null && !intentOpponent.trim().isEmpty()) {
            opponentName = intentOpponent;
        }
        tvOpponentName.setText(opponentName);

        boolean intentHost = getIntent().getBooleanExtra("IS_HOST", false);
        amHost = intentHost || P2PConnectionSingleton.getInstance().isGroupOwner();
        isMyTurn = amHost;

        setupQuestionIndicators(llPlayerIndicators);
        if (isPvpMode) setupQuestionIndicators(llOpponentIndicators);

        if (isPvpMode) {
            p2pManager = P2PConnectionSingleton.getInstance().getActiveManager();
            if (p2pManager == null) {
                Toast.makeText(this, "P2P соединение не активно.", Toast.LENGTH_LONG).show();
                finish();
                return;
            }

            persistence = new PersistenceManager(this);
            rawConnection = new P2PRawConnection(p2pManager, this);
            reliableConnection = new ReliableMultiplayerConnection(rawConnection);

            // Регистрация listener'а для старых GameDataModel сообщений (START_GAME/ANSWER_SUBMITTED/...)
            rawConnection.setOnGameDataListener(new P2PRawConnection.GameDataListener() {
                @Override
                public void onGameDataReceived(GameDataModel model) {
                    runOnUiThread(() -> {
                        switch (model.type) {
                            case START_GAME:
                                if (model.data instanceof List) {
                                    try {
                                        currentQuestions.clear();
                                        currentQuestions.addAll((List<Question>) model.data);
                                        gameInProgress = true;
                                        // клиент остаётся в ожидании хода — хост отправит TURN/INIT через reliable
                                        if (!amHost) {
                                            isMyTurn = false;
                                            stopWaitingVideo();
                                            showWaitingScreen();
                                        }
                                    } catch (ClassCastException e) {
                                        Log.e(TAG, "Error casting START_GAME data", e);
                                        endGame();
                                    }
                                }
                                break;
                            case ANSWER_SUBMITTED:
                                if (model.data instanceof PlayerAnswer) {
                                    PlayerAnswer pa = (PlayerAnswer) model.data;
                                    ImageView indicator = (ImageView) llOpponentIndicators.getChildAt(pa.questionIndex);
                                    if (indicator != null) indicator.setColorFilter(getColor(pa.isCorrect ? R.color.colorIndicatorGreen : R.color.colorIndicatorRed));

                                    if (amHost) {
                                        if (pa.isCorrect) opponentScore += 25;
                                        clientAnsweredCurrent = true;
                                        if (hostAnsweredCurrent) {
                                            new Handler(Looper.getMainLooper()).postDelayed(GameActivity.this::moveToNextQuestion, 800);
                                        }
                                    } else {
                                        if (pa.isCorrect) opponentScore += 25;
                                        hostAnsweredCurrent = true;
                                        isMyTurn = true;
                                        stopWaitingVideo();
                                        showQuestion(currentQuestionIndex);
                                    }
                                }
                                break;
                            case EMOTE_USED:
                                if (model.data instanceof EmoteAction) {
                                    String emoteId = ((EmoteAction) model.data).emoteName;
                                    showOpponentEmote(emoteId);
                                }
                                break;
                            case GAME_OVER:
                                if (gameInProgress) endGame();
                                break;
                        }
                    });
                }
            });

            // UI listener для надёжного контроллера ходов
            GameMultiplayerController.GameUIListener uiListener = new GameMultiplayerController.GameUIListener() {
                @Override public void onYourTurn() {
                    runOnUiThread(() -> {
                        isMyTurn = true;
                        stopWaitingVideo();
                        // Если вопросов ещё нет на хосте — загрузим и отправим их клиенту
                        if (amHost && currentQuestions.isEmpty()) {
                            loadQuestionsFromDB();
                            if (!currentQuestions.isEmpty()) {
                                gameInProgress = true;
                                // отправляем START_GAME старым форматом, чтобы более старые клиенты тоже получили вопросы
                                try { p2pManager.sendMessage(new GameDataModel(GameDataModel.DataType.START_GAME, (Serializable) currentQuestions)); } catch (Exception ignored) {}
                            } else {
                                Toast.makeText(GameActivity.this, "Не удалось загрузить вопросы для PVP.", Toast.LENGTH_LONG).show();
                                endGame();
                                return;
                            }
                        }
                        showQuestion(currentQuestionIndex);
                    });
                }
                @Override public void onWaitingTurn() {
                    runOnUiThread(() -> {
                        isMyTurn = false;
                        stopWaitingVideo();
                        showWaitingScreen();
                    });
                }
                @Override public void onScoresUpdated(int hostScore, int clientScore) {
                    runOnUiThread(() -> {
                        if (amHost) { localPlayerScore = hostScore; opponentScore = clientScore; }
                        else { localPlayerScore = clientScore; opponentScore = hostScore; }
                        tvPlayerStats.setText(getString(R.string.score_format, localPlayerScore));
                        tvOpponentStats.setText(getString(R.string.score_format, opponentScore));
                    });
                }
                @Override public void onGameOver(int hostScore, int clientScore) {
                    runOnUiThread(() -> {
                        if (amHost) { localPlayerScore = hostScore; opponentScore = clientScore; }
                        else { localPlayerScore = clientScore; opponentScore = hostScore; }
                        boolean isWinner = localPlayerScore > opponentScore;
                        String message;
                        if (localPlayerScore == opponentScore) message = "Ничья";
                        else message = isWinner ? "Победа!" : "Поражение!";
                        QuizApplication.getInstance().playSound(isWinner ? R.raw.victory : R.raw.defeat);
                        saveGameResults(isWinner);
                        Intent resultsIntent = new Intent(GameActivity.this, EndGameActivity.class);
                        resultsIntent.putExtra("MESSAGE", message);
                        resultsIntent.putExtra("IS_WINNER", isWinner);
                        resultsIntent.putExtra("LOCAL_SCORE", localPlayerScore);
                        resultsIntent.putExtra("OPPONENT_SCORE", opponentScore);
                        startActivity(resultsIntent);
                        finish();
                    });
                }
            };

            gameController = new GameMultiplayerController(reliableConnection, uiListener, amHost, persistence);

            // State listener: когда raw соединение установлено -> хост стартует контроллер
            rawConnection.setOnConnectionStateListener(new com.example.quizapp.multiplayer.RawConnection.OnConnectionStateListener() {
                @Override public void onConnected() {
                    // когда соединение поднято — если хост, гарантируем, что вопросы загружены и отправлены
                    if (amHost) {
                        // загрузка и отправка вопросов выполняется в onYourTurn() при первом вызове,
                        // но можно также прогрузить прямо здесь и отправить START_GAME старым способом:
                        if (currentQuestions.isEmpty()) {
                            loadQuestionsFromDB();
                            if (!currentQuestions.isEmpty()) {
                                gameInProgress = true;
                                try { p2pManager.sendMessage(new GameDataModel(GameDataModel.DataType.START_GAME, (Serializable) currentQuestions)); } catch (Exception ignored) {}
                            } else {
                                runOnUiThread(() -> {
                                    Toast.makeText(GameActivity.this, "Не удалось загрузить вопросы для PVP.", Toast.LENGTH_LONG).show();
                                    endGame();
                                });
                                return;
                            }
                        }
                        // Запускаем контроллер (устанавливает первый ход — host)
                        gameController.startGame();
                    } else {
                        runOnUiThread(() -> {
                            stopWaitingVideo();
                            showWaitingScreen();
                        });
                    }
                }
                @Override public void onDisconnected() {
                    runOnUiThread(() -> {
                        if (gameInProgress) {
                            Toast.makeText(GameActivity.this, "Противник отключился", Toast.LENGTH_LONG).show();
                            localPlayerScore += 20;
                            gameController.forceGameOver();
                        }
                    });
                }
            });

            // Если соединение уже поднято — стартуем
            if (rawConnection.isConnected()) {
                if (amHost) {
                    // убедимся, что вопросы загружены и отправлены
                    if (currentQuestions.isEmpty()) {
                        loadQuestionsFromDB();
                        if (!currentQuestions.isEmpty()) {
                            gameInProgress = true;
                            try { p2pManager.sendMessage(new GameDataModel(GameDataModel.DataType.START_GAME, (Serializable) currentQuestions)); } catch (Exception ignored) {}
                        } else {
                            Toast.makeText(this, "Не удалось загрузить вопросы для PVP.", Toast.LENGTH_LONG).show();
                            endGame();
                        }
                    }
                    gameController.startGame();
                } else {
                    showWaitingScreen();
                }
            } else {
                showWaitingScreen();
            }

            loadOwnedEmotes();
        } else {
            setupSinglePlayerMode();
        }

        QuizApplication.getInstance().stopBackgroundMusic();
    }

    private void initializeUI() {
        tvQuestion = findViewById(R.id.tv_question);
        tvTimer = findViewById(R.id.tv_timer);
        tvPlayerName = findViewById(R.id.tv_player_name);
        tvOpponentName = findViewById(R.id.tv_opponent_name);
        tvPlayerStats = findViewById(R.id.tv_player_stats);
        tvOpponentStats = findViewById(R.id.tv_opponent_stats);
        llPlayerIndicators = findViewById(R.id.ll_player_indicators);
        llOpponentIndicators = findViewById(R.id.ll_opponent_indicators);
        vWaitingScreen = findViewById(R.id.game_waiting_video_container);
        vGameContent = findViewById(R.id.game_content_layout);

        vvEmoteDisplay = findViewById(R.id.vv_emote_display);
        vvOpponentEmoteDisplay = findViewById(R.id.vv_opponent_emote_display);
        vvWaitingScreen = findViewById(R.id.vv_waiting_screen);

        answerButtons[0] = findViewById(R.id.btn_option_1);
        answerButtons[1] = findViewById(R.id.btn_option_2);
        answerButtons[2] = findViewById(R.id.btn_option_3);
        answerButtons[3] = findViewById(R.id.btn_option_4);

        for (int i = 0; i < 4; i++) {
            final int optionIndex = i + 1;
            answerButtons[i].setOnClickListener(v -> {
                if (!isPvpMode || isMyTurn) handleAnswerSubmission(optionIndex);
            });
        }

        findViewById(R.id.btn_emote_chat).setOnClickListener(v -> showEmoteSelectionDialog());
    }

    private void setupQuestionIndicators(LinearLayout layout) {
        layout.removeAllViews();
        for (int i = 0; i < TOTAL_QUESTIONS; i++) {
            ImageView indicator = new ImageView(this);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    (int) getResources().getDimension(R.dimen.indicator_size),
                    (int) getResources().getDimension(R.dimen.indicator_size));
            params.setMargins(8, 0, 8, 0);
            indicator.setLayoutParams(params);
            indicator.setImageResource(R.drawable.ic_circle);
            indicator.setColorFilter(getColor(R.color.colorLightGray));
            layout.addView(indicator);
        }
    }

    private void loadLocalPlayerInfo() {
        QuizDatabaseHelper dbHelper = QuizDatabaseHelper.getInstance(this);
        Cursor cursor = null;
        try {
            cursor = dbHelper.getReadableDatabase().query(
                    QuizDatabaseHelper.TABLE_PLAYER_STATS,
                    null, QuizDatabaseHelper.STATS_COLUMN_ID + "=1", null, null, null, null);

            if (cursor != null && cursor.moveToFirst()) {
                localPlayerName = cursor.getString(cursor.getColumnIndexOrThrow(QuizDatabaseHelper.STATS_COLUMN_NAME));
                int singleWins = cursor.getInt(cursor.getColumnIndexOrThrow(QuizDatabaseHelper.STATS_COLUMN_SINGLE_WINS));
                int pvpWins = cursor.getInt(cursor.getColumnIndexOrThrow(QuizDatabaseHelper.STATS_COLUMN_PVP_WINS));

                tvPlayerName.setText(localPlayerName != null ? localPlayerName : "noname");
                if (!isPvpMode) tvPlayerStats.setText(getString(R.string.wins_format, singleWins));
                else tvPlayerStats.setText(getString(R.string.wins_format, pvpWins));
            } else {
                localPlayerName = "noname";
                tvPlayerName.setText(localPlayerName);
            }
        } catch (Exception e) {
            Log.w(TAG, "loadLocalPlayerInfo: DB read failed", e);
            localPlayerName = "noname";
            tvPlayerName.setText(localPlayerName);
        } finally {
            if (cursor != null) cursor.close();
        }
    }

    private void loadOwnedEmotes() {
        try {
            QuizDatabaseHelper db = QuizDatabaseHelper.getInstance(this);
            List<String> owned = db.getOwnedEmotes();
            if (owned != null) ownedEmotes.addAll(owned);
            Log.d(TAG, "Owned emotes: " + ownedEmotes);
        } catch (Exception e) {
            Log.w(TAG, "loadOwnedEmotes failed", e);
        }
    }

    private void setupSinglePlayerMode() {
        opponentName = "AI Opponent";
        tvOpponentName.setVisibility(View.GONE);
        tvOpponentStats.setVisibility(View.GONE);
        llOpponentIndicators.setVisibility(View.GONE);
        findViewById(R.id.btn_emote_chat).setVisibility(View.GONE);

        vWaitingScreen.setVisibility(View.GONE);
        vGameContent.setVisibility(View.VISIBLE);

        loadQuestionsFromDB();
        if (!currentQuestions.isEmpty()) {
            gameInProgress = true;
            showQuestion(currentQuestionIndex);
        } else {
            Toast.makeText(this, "Вопросы не загружены.", Toast.LENGTH_LONG).show();
            finish();
        }
    }

    private void loadQuestionsFromDB() {
        QuizDatabaseHelper dbHelper = QuizDatabaseHelper.getInstance(this);
        currentQuestions.clear();
        Cursor cursor = dbHelper.getReadableDatabase().rawQuery(
                "SELECT * FROM " + QuizDatabaseHelper.TABLE_QUESTIONS + " ORDER BY RANDOM() LIMIT " + TOTAL_QUESTIONS,
                null);

        try {
            if (cursor.moveToFirst()) {
                do {
                    Question q = new Question();
                    q.id = cursor.getInt(cursor.getColumnIndexOrThrow(QuizDatabaseHelper.COLUMN_ID));
                    q.question = cursor.getString(cursor.getColumnIndexOrThrow(QuizDatabaseHelper.COLUMN_QUESTION));
                    q.options = new String[]{
                            cursor.getString(cursor.getColumnIndexOrThrow(QuizDatabaseHelper.COLUMN_OPTION1)),
                            cursor.getString(cursor.getColumnIndexOrThrow(QuizDatabaseHelper.COLUMN_OPTION2)),
                            cursor.getString(cursor.getColumnIndexOrThrow(QuizDatabaseHelper.COLUMN_OPTION3)),
                            cursor.getString(cursor.getColumnIndexOrThrow(QuizDatabaseHelper.COLUMN_OPTION4))
                    };
                    q.answerNum = cursor.getInt(cursor.getColumnIndexOrThrow(QuizDatabaseHelper.COLUMN_ANSWER_NUM));
                    currentQuestions.add(q);
                } while (cursor.moveToNext());
            }
        } finally {
            if (cursor != null) cursor.close();
        }
    }

    private void showQuestion(int index) {
        if (index >= currentQuestions.size()) {
            endGame();
            return;
        }

        currentQuestionIndex = index;
        Question q = currentQuestions.get(index);

        tvQuestion.setText(q.question);
        for (int i = 0; i < 4; i++) {
            answerButtons[i].setText(q.options[i]);
            answerButtons[i].setEnabled(true);
            answerButtons[i].setBackgroundTintList(null);
            answerButtons[i].setBackgroundColor(getColor(R.color.colorDefaultButton));
        }

        stopWaitingVideo();

        vWaitingScreen.setVisibility(View.GONE);
        vGameContent.setVisibility(View.VISIBLE);

        startTimer();
    }

    private void showWaitingScreen() {
        vGameContent.setVisibility(View.GONE);
        vWaitingScreen.setVisibility(View.VISIBLE);

        TextView vsText = findViewById(R.id.tv_vs_screen);
        vsText.setText(R.string.waiting_for_opponent);

        int waitingRes = getResources().getIdentifier("waiting_screen", "raw", getPackageName());
        if (waitingRes != 0 && vvWaitingScreen != null) {
            vvWaitingScreen.setVisibility(View.VISIBLE);
            Uri uri = Uri.parse("android.resource://" + getPackageName() + "/" + waitingRes);
            vvWaitingScreen.setVideoURI(uri);
            vvWaitingScreen.setOnPreparedListener(mp -> {
                mp.setLooping(true);
                vvWaitingScreen.start();
            });
        } else {
            Animation anim = new AlphaAnimation(0.0f, 1.0f);
            anim.setDuration(500);
            anim.setStartOffset(20);
            anim.setRepeatMode(Animation.REVERSE);
            anim.setRepeatCount(Animation.INFINITE);
            vWaitingScreen.startAnimation(anim);
        }

        stopTimer();
    }

    private void stopWaitingVideo() {
        if (vvWaitingScreen != null && vvWaitingScreen.isPlaying()) {
            vvWaitingScreen.stopPlayback();
            vvWaitingScreen.setVisibility(View.GONE);
        }
        if (vvOpponentEmoteDisplay != null && vvOpponentEmoteDisplay.isPlaying()) {
            vvOpponentEmoteDisplay.stopPlayback();
            vvOpponentEmoteDisplay.setVisibility(View.GONE);
        }
        vWaitingScreen.clearAnimation();
    }

    private void startTimer() {
        if (gameTimer != null) gameTimer.cancel();

        gameTimer = new CountDownTimer(TIMER_DURATION_MS, 1000) {
            @Override public void onTick(long millisUntilFinished) {
                long seconds = millisUntilFinished / 1000;
                tvTimer.setText(getString(R.string.timer_format, seconds));
            }
            @Override public void onFinish() {
                handleAnswerSubmission(0);
            }
        }.start();
    }

    private void stopTimer() {
        if (gameTimer != null) { gameTimer.cancel(); gameTimer = null; }
        tvTimer.setText(getString(R.string.timer_format, 0L));
    }

    private void handleAnswerSubmission(int selectedOption) {
        if (!isPvpMode) {
            stopTimer();
            Question q = currentQuestions.get(currentQuestionIndex);
            boolean isCorrect = selectedOption > 0 && selectedOption == q.answerNum;
            updateAnswerUI(selectedOption, q.answerNum, true);
            if (isCorrect) { localPlayerScore += 20; QuizApplication.getInstance().playSound(R.raw.correct); }
            else if (selectedOption > 0) { QuizApplication.getInstance().playSound(R.raw.incorrect); }
            new Handler(Looper.getMainLooper()).postDelayed(this::moveToNextQuestion, 1500);
            return;
        }

        stopTimer();
        Question q = currentQuestions.get(currentQuestionIndex);
        boolean isCorrect = selectedOption > 0 && selectedOption == q.answerNum;

        updateAnswerUI(selectedOption, q.answerNum, true);

        if (isCorrect) {
            localPlayerScore += 25;
            QuizApplication.getInstance().playSound(R.raw.correct);
        } else if (selectedOption > 0) {
            QuizApplication.getInstance().playSound(R.raw.incorrect);
        }

        // Уведомляем контроллер о локальном ответе (reliable layer отправит ANSWER и TURN)
        if (gameController != null) gameController.onLocalAnswer(isCorrect);

        if (amHost) hostAnsweredCurrent = true; else clientAnsweredCurrent = true;

        isMyTurn = false;
        stopWaitingVideo();
        showWaitingScreen();
    }

    private void updateAnswerUI(int selectedOption, int correctOption, boolean isLocal) {
        for (int i = 0; i < 4; i++) {
            if (i + 1 == correctOption) {
                answerButtons[i].setBackgroundColor(getColor(R.color.colorCorrectAnswer));
            } else if (i + 1 == selectedOption) {
                answerButtons[i].setBackgroundColor(getColor(R.color.colorWrongAnswer));
            }
            answerButtons[i].setEnabled(false);
        }

        ImageView indicator = (ImageView) (isLocal ? llPlayerIndicators.getChildAt(currentQuestionIndex) : llOpponentIndicators.getChildAt(currentQuestionIndex));
        if (indicator != null) {
            indicator.setColorFilter(getColor(selectedOption > 0 && selectedOption == correctOption ?
                    R.color.colorIndicatorGreen : R.color.colorIndicatorRed));
        }
    }

    private void moveToNextQuestion() {
        currentQuestionIndex++;
        hostAnsweredCurrent = false;
        clientAnsweredCurrent = false;
        stopWaitingVideo();
        if (currentQuestionIndex < TOTAL_QUESTIONS) {
            if (isPvpMode) {
                vGameContent.setVisibility(View.GONE);
                showWaitingScreen();
            } else {
                showQuestion(currentQuestionIndex);
            }
        } else {
            endGame();
        }
    }

    private void endGame() {
        if (!gameInProgress) return;
        gameInProgress = false;
        stopTimer();
        stopWaitingVideo();

        boolean isWinner = localPlayerScore > opponentScore;
        String message;
        if (isPvpMode) {
            if (localPlayerScore == opponentScore) message = "Ничья";
            else message = isWinner ? "Победа!" : "Поражение!";
            QuizApplication.getInstance().playSound(isWinner ? R.raw.victory : R.raw.defeat);
        } else {
            message = localPlayerScore > 0 ? "Одиночная игра завершена" : "Игра провалена.";
            QuizApplication.getInstance().playSound(localPlayerName != null ? R.raw.victory : R.raw.defeat);
        }

        saveGameResults(isWinner);

        if (isPvpMode && rawConnection != null && reliableConnection != null) {
            if (gameController != null) gameController.forceGameOver();
            P2PConnectionSingleton.getInstance().clear();
        }

        Intent resultsIntent = new Intent(this, EndGameActivity.class);
        resultsIntent.putExtra("MESSAGE", message);
        resultsIntent.putExtra("IS_WINNER", isWinner);
        resultsIntent.putExtra("LOCAL_SCORE", localPlayerScore);
        resultsIntent.putExtra("OPPONENT_SCORE", opponentScore);
        startActivity(resultsIntent);
        finish();
    }

    private void saveGameResults(boolean isWinner) {
        QuizDatabaseHelper dbHelper = QuizDatabaseHelper.getInstance(this);
        dbHelper.updatePlayerStats(localPlayerScore, isPvpMode, isWinner);
    }

    // EMOTES
    private void showEmoteSelectionDialog() {
        List<String> owned = new ArrayList<>(ownedEmotes);
        if (owned.isEmpty()) {
            Toast.makeText(this, "У вас нет купленных эмоций.", Toast.LENGTH_SHORT).show();
            return;
        }

        String[] ownedArray = owned.toArray(new String[0]);
        String[] displayNames = new String[ownedArray.length];
        for (int i = 0; i < ownedArray.length; i++) displayNames[i] = ownedArray[i];

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("Выберите эмоцию");
        builder.setItems(displayNames, (dialog, which) -> {
            String selectedEmoteId = ownedArray[which];
            String resName = normalizeEmoteIdToResourceName(selectedEmoteId);
            showLocalEmote(resName);
            // Старый формат EMOTE_USED отправляем напрямую через p2pManager (best-effort)
            if (p2pManager != null) {
                try {
                    p2pManager.sendMessage(new GameDataModel(GameDataModel.DataType.EMOTE_USED, new EmoteAction(resName)));
                } catch (Exception e) {
                    Log.w(TAG, "Failed to send EMOTE_USED", e);
                }
            }
        });
        builder.show();
    }

    private String normalizeEmoteIdToResourceName(String id) {
        if (id == null) return "";
        String res = id;
        int dot = res.lastIndexOf('.');
        if (dot > 0) res = res.substring(0, dot);
        if (res.startsWith("emote_")) res = res.substring("emote_".length());
        return res;
    }

    private void playEmoteVideo(VideoView videoView, String emoteName) {
        if (emoteName == null || emoteName.isEmpty()) return;
        String resName = normalizeEmoteIdToResourceName(emoteName);
        int resourceId = getResources().getIdentifier(resName, "raw", getPackageName());
        if (resourceId != 0) {
            videoView.setVisibility(View.VISIBLE);
            Uri uri = Uri.parse("android.resource://" + getPackageName() + "/" + resourceId);
            videoView.setVideoURI(uri);
            videoView.setOnPreparedListener(mp -> {
                mp.setLooping(false);
                videoView.start();
            });
            videoView.setOnCompletionListener(mp -> videoView.setVisibility(View.GONE));
        } else {
            Log.w(TAG, "Emote resource not found: " + emoteName + " (tried " + resName + ")");
        }
    }

    private void showLocalEmote(String emoteName) { playEmoteVideo(vvEmoteDisplay, emoteName); }
    private void showOpponentEmote(String emoteName) { playEmoteVideo(vvOpponentEmoteDisplay, emoteName); }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (gameTimer != null) gameTimer.cancel();
        stopWaitingVideo();
        QuizApplication.getInstance().startBackgroundMusic();
        if (reliableConnection != null) reliableConnection.close();
        if (rawConnection != null) rawConnection.close();
    }

    @Override public void onBackPressed() {
        new AlertDialog.Builder(this)
                .setTitle("Выход из игры")
                .setMessage("Вы уверены, что хотите выйти? Вы проиграете игру.")
                .setPositiveButton("Выйти", (dialog, which) -> {
                    if (isPvpMode && gameController != null) {
                        gameController.forceGameOver();
                    }
                    localPlayerScore = 0;
                    opponentScore = isPvpMode ? 20 : 0;
                    endGame();
                })
                .setNegativeButton("Отмена", null)
                .show();
    }
}