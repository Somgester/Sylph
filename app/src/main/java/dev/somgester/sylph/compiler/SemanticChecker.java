package dev.somgester.sylph.compiler;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

final class SemanticChecker {

    record Diagnostic(String message, int start, int end) { }

    private SemanticChecker() { }

    static List<Diagnostic> check(Parser.Program program) {
        Set<String> declared = new HashSet<>();
        List<Diagnostic> diagnostics = new ArrayList<>();
        for (Parser.Declaration declaration : program.declarations()) {
            Lexer.Token name = declaration.name();
            if (declared.contains(name.text())) {
                report(diagnostics, name, "Variable '" + name.text() + "' is already declared.");
            }
            checkExpression(declaration.initializer(), declared, diagnostics);
            declared.add(name.text());
        }
        return List.copyOf(diagnostics);
    }

    private static void checkExpression(Parser.Expression expression, Set<String> declared,
            List<Diagnostic> diagnostics) {
        // A long chain of binary operators can produce a deep left branch.
        Deque<Parser.Expression> pending = new ArrayDeque<>();
        pending.push(expression);
        while (!pending.isEmpty()) {
            switch (pending.pop()) {
                case Parser.IntegerLiteral literal -> checkInteger(literal.token(), false, diagnostics);
                case Parser.Name name -> {
                    Lexer.Token token = name.token();
                    if (!declared.contains(token.text())) {
                        report(diagnostics, token, "Variable '" + token.text() + "' is not declared before use.");
                    }
                }
                case Parser.Unary unary -> {
                    if (unary.operator().kind() == Lexer.Kind.MINUS
                            && unary.operand() instanceof Parser.IntegerLiteral literal) {
                        checkInteger(literal.token(), true, diagnostics);
                    } else {
                        pending.push(unary.operand());
                    }
                }
                case Parser.Binary binary -> {
                    pending.push(binary.right());
                    pending.push(binary.left());
                }
            }
        }
    }

    private static void checkInteger(Lexer.Token token, boolean negative, List<Diagnostic> diagnostics) {
        try {
            Integer.parseInt(negative ? "-" + token.text() : token.text());
        } catch (NumberFormatException outOfRange) {
            report(diagnostics, token, "Integer is outside the signed 32-bit range.");
        }
    }

    private static void report(List<Diagnostic> diagnostics, Lexer.Token token, String message) {
        diagnostics.add(new Diagnostic(message, token.start(), token.end()));
    }
}
