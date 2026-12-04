package dev.somgester.sylph.compiler;

import java.util.ArrayList;
import java.util.List;

final class Parser {

    private static final int MAX_NESTING = 128;

    record Program(List<Declaration> declarations) {
        Program {
            declarations = List.copyOf(declarations);
        }
    }

    record Declaration(Lexer.Token name, Expression initializer) { }

    sealed interface Expression permits IntegerLiteral, Name, Unary, Binary { }

    record IntegerLiteral(Lexer.Token token) implements Expression { }

    record Name(Lexer.Token token) implements Expression { }

    record Unary(Lexer.Token operator, Expression operand) implements Expression { }

    record Binary(Expression left, Lexer.Token operator, Expression right) implements Expression { }

    static final class SyntaxError extends RuntimeException {

        private static final long serialVersionUID = 1L;

        private final int start;

        private final int end;

        private SyntaxError(String message, Lexer.Token token) {
            super(message);
            start = token.start();
            end = token.end();
        }

        int start() {
            return start;
        }

        int end() {
            return end;
        }
    }

    private final List<Lexer.Token> tokens;

    private int index;

    private Parser(List<Lexer.Token> tokens) {
        this.tokens = tokens;
    }

    static Program parse(String source) {
        return new Parser(Lexer.tokenize(source)).program();
    }

    private Program program() {
        List<Declaration> declarations = new ArrayList<>();
        while (current().kind() != Lexer.Kind.END) {
            expect(Lexer.Kind.LET, "Expected 'let'.");
            Lexer.Token name = expect(Lexer.Kind.IDENTIFIER, "Expected a variable name.");
            expect(Lexer.Kind.EQUALS, "Expected '=' after the variable name.");
            Expression initializer = sum(0);
            expect(Lexer.Kind.SEMICOLON, "Expected ';' after the declaration.");
            declarations.add(new Declaration(name, initializer));
        }
        return new Program(declarations);
    }

    private Expression sum(int depth) {
        Expression left = product(depth);
        while (current().kind() == Lexer.Kind.PLUS || current().kind() == Lexer.Kind.MINUS) {
            Lexer.Token operator = advance();
            left = new Binary(left, operator, product(depth));
        }
        return left;
    }

    private Expression product(int depth) {
        Expression left = operand(depth);
        while (current().kind() == Lexer.Kind.STAR || current().kind() == Lexer.Kind.SLASH) {
            Lexer.Token operator = advance();
            left = new Binary(left, operator, operand(depth));
        }
        return left;
    }

    private Expression operand(int depth) {
        if (depth >= MAX_NESTING) {
            throw error("Expression is nested too deeply.");
        }
        return switch (current().kind()) {
            case INTEGER -> new IntegerLiteral(advance());
            case IDENTIFIER -> new Name(advance());
            case MINUS, PLUS -> {
                Lexer.Token operator = advance();
                yield new Unary(operator, operand(depth + 1));
            }
            case LEFT_PAREN -> {
                advance();
                Expression expression = sum(depth + 1);
                expect(Lexer.Kind.RIGHT_PAREN, "Expected ')' after the expression.");
                yield expression;
            }
            default -> throw error("Expected an integer, variable name, or parenthesized expression.");
        };
    }

    private Lexer.Token expect(Lexer.Kind kind, String message) {
        if (current().kind() != kind) {
            throw error(message);
        }
        return advance();
    }

    private SyntaxError error(String message) {
        Lexer.Token token = current();
        return new SyntaxError(token.kind() == Lexer.Kind.INVALID ? "Unexpected character." : message, token);
    }

    private Lexer.Token current() {
        return tokens.get(index);
    }

    private Lexer.Token advance() {
        return tokens.get(index++);
    }
}
