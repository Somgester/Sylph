package dev.somgester.sylph.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class SemanticCheckerTest {

    @Test
    void acceptsEarlierDeclarationsAndBothIntegerBoundaries() {
        assertTrue(SemanticChecker.check(Parser.parse(
                "let min = -2147483648; let max = 2147483647; let sum = min + max;")).isEmpty());
    }

    @Test
    void reportsSelfReferencesForwardReferencesAndDuplicatesInSourceOrder() {
        String source = "let a = a + b; let b = 1; let a = b;";
        assertEquals(List.of(
                new SemanticChecker.Diagnostic("Variable 'a' is not declared before use.", 8, 9),
                new SemanticChecker.Diagnostic("Variable 'b' is not declared before use.", 12, 13),
                new SemanticChecker.Diagnostic("Variable 'a' is already declared.", 30, 31)),
                SemanticChecker.check(Parser.parse(source)));
    }

    @Test
    void rejectsValuesOutsideTheSignedIntegerRange() {
        var diagnostics = SemanticChecker.check(Parser.parse("let big = 2147483648; let small = -2147483649;"));
        assertEquals(List.of(
                new SemanticChecker.Diagnostic("Integer is outside the signed 32-bit range.", 10, 20),
                new SemanticChecker.Diagnostic("Integer is outside the signed 32-bit range.", 35, 45)),
                diagnostics);
    }

    @Test
    void checksLongOperatorChainsWithoutRecursing() {
        assertTrue(SemanticChecker.check(Parser.parse("let value = 1" + " + 1".repeat(20_000) + ";")).isEmpty());
    }
}
