package dev.somgester.sylph.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class ParserTest {

    @Test
    void parsesDeclarationsInOrderAndAppliesArithmeticPrecedence() {
        var declarations = Parser.parse("let a = 2 + 3 * 4; let b = a - 1 - 2;").declarations();
        assertEquals(List.of("a", "b"), declarations.stream().map(item -> item.name().text()).toList());

        var addition = assertInstanceOf(Parser.Binary.class, declarations.getFirst().initializer());
        assertEquals(Lexer.Kind.PLUS, addition.operator().kind());
        assertEquals("2", assertInstanceOf(Parser.IntegerLiteral.class, addition.left()).token().text());
        var multiplication = assertInstanceOf(Parser.Binary.class, addition.right());
        assertEquals(Lexer.Kind.STAR, multiplication.operator().kind());

        var subtraction = assertInstanceOf(Parser.Binary.class, declarations.getLast().initializer());
        assertEquals(Lexer.Kind.MINUS, subtraction.operator().kind());
        assertEquals("2", assertInstanceOf(Parser.IntegerLiteral.class, subtraction.right()).token().text());
        var firstSubtraction = assertInstanceOf(Parser.Binary.class, subtraction.left());
        assertEquals(Lexer.Kind.MINUS, firstSubtraction.operator().kind());
        assertEquals("a", assertInstanceOf(Parser.Name.class, firstSubtraction.left()).token().text());
    }

    @Test
    void parsesUnaryOperatorsAndParentheses() {
        var declaration = Parser.parse("let result = -(1 + 2) / +3;").declarations().getFirst();
        var division = assertInstanceOf(Parser.Binary.class, declaration.initializer());
        assertEquals(Lexer.Kind.SLASH, division.operator().kind());
        var negation = assertInstanceOf(Parser.Unary.class, division.left());
        assertEquals(Lexer.Kind.MINUS, negation.operator().kind());
        assertEquals(Lexer.Kind.PLUS, assertInstanceOf(Parser.Binary.class, negation.operand()).operator().kind());
        assertEquals(Lexer.Kind.PLUS, assertInstanceOf(Parser.Unary.class, division.right()).operator().kind());
    }

    @Test
    void reportsMissingTokensAndInvalidCharactersAtTheirSourceOffsets() {
        var missingParen = assertThrows(Parser.SyntaxError.class, () -> Parser.parse("let x = (1;"));
        assertEquals("Expected ')' after the expression.", missingParen.getMessage());
        assertEquals(10, missingParen.start());
        assertEquals(11, missingParen.end());

        var missingSemicolon = assertThrows(Parser.SyntaxError.class, () -> Parser.parse("let x = 1"));
        assertEquals("Expected ';' after the declaration.", missingSemicolon.getMessage());
        assertEquals(9, missingSemicolon.start());
        assertEquals(9, missingSemicolon.end());

        var invalid = assertThrows(Parser.SyntaxError.class, () -> Parser.parse("let x = 😀;"));
        assertEquals("Unexpected character.", invalid.getMessage());
        assertEquals(8, invalid.start());
        assertEquals(10, invalid.end());
    }

    @Test
    void acceptsEmptyProgramsAndRejectsExcessiveNesting() {
        assertTrue(Parser.parse(" // empty").declarations().isEmpty());
        var error = assertThrows(Parser.SyntaxError.class,
                () -> Parser.parse("let x = " + "(".repeat(1000) + "1;"));
        assertEquals("Expression is nested too deeply.", error.getMessage());
    }
}
