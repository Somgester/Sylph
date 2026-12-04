package dev.somgester.sylph;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class WorkModeRevealTest {

    @Test
    void revealsCodeAndExplanationTogetherOneLineAtATime() {
        var reveal = new WorkModeReveal();
        reveal.receive("if (ready) {", Optional.of("Only run this block when ready."));
        reveal.receive("    run();", Optional.of("Start the work."));
        reveal.receive("}", Optional.empty());
        assertEquals(new WorkModeReveal.Line(1, "if (ready) {", Optional.of("Only run this block when ready.")),
                reveal.revealNext().orElseThrow());
        assertEquals(new WorkModeReveal.Line(2, "    run();", Optional.of("Start the work.")),
                reveal.revealNext().orElseThrow());
        assertEquals(new WorkModeReveal.Line(3, "}", Optional.empty()), reveal.revealNext().orElseThrow());
        assertTrue(reveal.revealNext().isEmpty());
    }

    @Test
    void continuesReceivingWhilePausedAndResumesInOrder() {
        var reveal = new WorkModeReveal();
        reveal.receive("first();", Optional.empty());
        assertEquals(1, reveal.revealNext().orElseThrow().number());
        reveal.receive("second();", Optional.empty());
        reveal.pause();
        reveal.receive("third();", Optional.empty());
        assertTrue(reveal.revealNext().isEmpty());

        reveal.resume();
        assertEquals(new WorkModeReveal.Line(2, "second();", Optional.empty()), reveal.revealNext().orElseThrow());
        reveal.pause();
        assertTrue(reveal.revealNext().isEmpty());
        reveal.resume();
        assertEquals(new WorkModeReveal.Line(3, "third();", Optional.empty()), reveal.revealNext().orElseThrow());
        assertTrue(reveal.revealNext().isEmpty());
    }
}
