package dev.somgester.sylph.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;

class LexerTest {

    @Test
    void recognizesDeclarationsArithmeticAndComments() {
        var tokens = Lexer.tokenize("let total2 = (20 - 4) / 2 + 3 * 5; // result\r\nletdown");
        assertEquals(List.of(Lexer.Kind.LET, Lexer.Kind.IDENTIFIER, Lexer.Kind.EQUALS, Lexer.Kind.LEFT_PAREN,
                Lexer.Kind.INTEGER, Lexer.Kind.MINUS, Lexer.Kind.INTEGER, Lexer.Kind.RIGHT_PAREN, Lexer.Kind.SLASH,
                Lexer.Kind.INTEGER, Lexer.Kind.PLUS, Lexer.Kind.INTEGER, Lexer.Kind.STAR, Lexer.Kind.INTEGER,
                Lexer.Kind.SEMICOLON, Lexer.Kind.IDENTIFIER, Lexer.Kind.END),
                tokens.stream().map(Lexer.Token::kind).toList());
        assertEquals(new Lexer.Token(Lexer.Kind.IDENTIFIER, "total2", 4, 10), tokens.get(1));
        assertEquals("letdown", tokens.get(15).text());
    }

    @Test
    void reportsInvalidCharactersWithEditorOffsetsAndKeepsScanning() {
        assertEquals(List.of(
                new Lexer.Token(Lexer.Kind.IDENTIFIER, "𐐀2", 0, 3),
                new Lexer.Token(Lexer.Kind.INVALID, "😀", 3, 5),
                new Lexer.Token(Lexer.Kind.INVALID, "@", 5, 6),
                new Lexer.Token(Lexer.Kind.INTEGER, "7", 6, 7),
                new Lexer.Token(Lexer.Kind.END, "", 7, 7)), Lexer.tokenize("𐐀2😀@7"));
    }

    @Test
    void emitsAnEndTokenForEmptyInputAndTrailingComments() {
        assertEquals(List.of(new Lexer.Token(Lexer.Kind.END, "", 0, 0)), Lexer.tokenize(""));
        assertEquals(List.of(new Lexer.Token(Lexer.Kind.END, "", 6, 6)), Lexer.tokenize(" // hi"));
    }
}
