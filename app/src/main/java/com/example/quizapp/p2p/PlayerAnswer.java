package com.example.quizapp.p2p;

import java.io.Serializable;

/**
 * Модель ответа игрока для обмена по P2P.
 * Сериализуемая и минимально необходимая для корректной синхронизации вопросов.
 */
public class PlayerAnswer implements Serializable {
    private static final long serialVersionUID = 1L;

    // индекс вопроса (в наборе вопросов, 0-based)
    public final int questionIndex;
    // выбранный вариант (0 = таймаут / не ответил, 1-4 = варианты)
    public final int selectedOption;
    // правильно ли выбран вариант
    public final boolean isCorrect;
    // флаг, указывающий, что это локальный отправленный ответ (может быть полезен в логике)
    public final boolean fromLocal;

    public PlayerAnswer(int questionIndex, int selectedOption, boolean isCorrect, boolean fromLocal) {
        this.questionIndex = questionIndex;
        this.selectedOption = selectedOption;
        this.isCorrect = isCorrect;
        this.fromLocal = fromLocal;
    }

    @Override
    public String toString() {
        return "PlayerAnswer{" +
                "questionIndex=" + questionIndex +
                ", selectedOption=" + selectedOption +
                ", isCorrect=" + isCorrect +
                ", fromLocal=" + fromLocal +
                '}';
    }
}