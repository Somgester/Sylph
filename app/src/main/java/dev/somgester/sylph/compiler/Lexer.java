package dev.somgester.sylph.compiler;

import java.util.ArrayList;
import java.util.List;

final class Lexer {

    enum Kind {
        LET, IDENTIFIER, INTEGER, EQUALS, PLUS, MINUS, STAR, SLASH,
        LEFT_PAREN, RIGHT_PAREN, SEMICOLON, INVALID, END
    }

    // Half-open UTF-16 offsets match the editor's document offsets.
    record Token(Kind kind, String text, int start, int end) { }

    private final String source;

    private int offset;

    private Lexer(String source) {
        this.source = source;
    }

    static List<Token> tokenize(String source) {
        return new Lexer(source).scan();
    }

    private List<Token> scan() {
        List<Token> tokens = new ArrayList<>();
        while (offset < source.length()) {
            int start = offset;
            int character = source.codePointAt(offset);
            offset += Character.charCount(character);
            if (Character.isWhitespace(character)) {
                continue;
            }
            if (character == '/' && offset < source.length() && source.charAt(offset) == '/') {
                while (offset < source.length() && source.charAt(offset) != '\r' && source.charAt(offset) != '\n') {
                    offset++;
                }
                continue;
            }
            Kind kind = readKind(character, start);
            tokens.add(new Token(kind, source.substring(start, offset), start, offset));
        }
        tokens.add(new Token(Kind.END, "", offset, offset));
        return List.copyOf(tokens);
    }

    private Kind readKind(int character, int start) {
        if (identifierStart(character)) {
            while (offset < source.length()) {
                int next = source.codePointAt(offset);
                if (!identifierStart(next) && !digit(next)) {
                    break;
                }
                offset += Character.charCount(next);
            }
            return offset - start == 3 && source.startsWith("let", start) ? Kind.LET : Kind.IDENTIFIER;
        }
        if (digit(character)) {
            while (offset < source.length() && digit(source.charAt(offset))) {
                offset++;
            }
            return Kind.INTEGER;
        }
        return switch (character) {
            case '=' -> Kind.EQUALS;
            case '+' -> Kind.PLUS;
            case '-' -> Kind.MINUS;
            case '*' -> Kind.STAR;
            case '/' -> Kind.SLASH;
            case '(' -> Kind.LEFT_PAREN;
            case ')' -> Kind.RIGHT_PAREN;
            case ';' -> Kind.SEMICOLON;
            default -> Kind.INVALID;
        };
    }

    private static boolean identifierStart(int character) {
        return character == '_' || Character.isLetter(character);
    }

    private static boolean digit(int character) {
        return character >= '0' && character <= '9';
    }
}
