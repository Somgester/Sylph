package dev.somgester.sylph;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.Optional;

/**
 * Buffers ordered code and explanation pairs for one Work Mode response.
 * The client calls these methods from its UI thread.
 */
final class WorkModeReveal {

    record Line(int number, String code, Optional<String> explanation) { }

    private final Deque<Line> pending = new ArrayDeque<>();

    private int nextLineNumber = 1;

    private boolean paused;

    void receive(String code, Optional<String> explanation) {
        pending.addLast(new Line(nextLineNumber, Objects.requireNonNull(code), Objects.requireNonNull(explanation)));
        nextLineNumber++;
    }

    Optional<Line> revealNext() {
        return paused ? Optional.empty() : Optional.ofNullable(pending.pollFirst());
    }

    void pause() {
        paused = true;
    }

    void resume() {
        paused = false;
    }
}
