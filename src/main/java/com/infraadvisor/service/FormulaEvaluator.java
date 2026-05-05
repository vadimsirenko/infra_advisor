package com.infraadvisor.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Безопасный разбор формул правил (аналог {@code formula.py}): числа, метрики как имена,
 * {@code + - * / %}, сравнения, {@code and or not}, скобки, {@code abs round min max}.
 */
public final class FormulaEvaluator {

    private FormulaEvaluator() {}

    public static Set<String> extractVars(String formula) {
        Set<String> out = new HashSet<>();
        if (formula == null) {
            return out;
        }
        Lexer lx = new Lexer(formula);
        Token t;
        while ((t = lx.next()).type != TokenType.EOF) {
            if (t.type == TokenType.IDENT && !isKeyword(t.text)) {
                out.add(t.text);
            }
        }
        return out;
    }

    public static Result evaluate(String formula, Map<String, Double> ctx) {
        if (formula == null || formula.isBlank()) {
            return Result.err("Empty formula");
        }
        try {
            Parser p = new Parser(formula, ctx);
            Object v = p.parseExpr();
            p.expect(TokenType.EOF);
            if (v instanceof Boolean b) {
                return Result.ok(b);
            }
            if (v instanceof Number n) {
                return Result.ok(n.doubleValue() != 0.0);
            }
            return Result.err("Formula is not boolean");
        } catch (FormulaException e) {
            return Result.err(e.getMessage());
        } catch (RuntimeException e) {
            return Result.err("Formula error: " + e.getMessage());
        }
    }

    private static boolean isKeyword(String s) {
        return switch (s) {
            case "and", "or", "not", "true", "false" -> true;
            default -> false;
        };
    }

    public record Result(boolean fired, String error) {
        public static Result ok(boolean fired) {
            return new Result(fired, null);
        }

        public static Result err(String msg) {
            return new Result(false, msg);
        }
    }

    private static final class FormulaException extends Exception {
        FormulaException(String m) {
            super(m);
        }
    }

    private enum TokenType {
        EOF,
        NUMBER,
        IDENT,
        PLUS,
        MINUS,
        STAR,
        SLASH,
        PERCENT,
        LPAREN,
        RPAREN,
        COMMA,
        LT,
        LTE,
        GT,
        GTE,
        EQ,
        NEQ
    }

    private record Token(TokenType type, String text, Double num) {}

    private static final class Lexer {
        private final String s;
        private int i;

        Lexer(String s) {
            this.s = s;
        }

        Token next() {
            skipWs();
            if (i >= s.length()) {
                return new Token(TokenType.EOF, "", null);
            }
            char c = s.charAt(i);
            if (Character.isDigit(c) || c == '.') {
                return number();
            }
            if (Character.isJavaIdentifierStart(c)) {
                return ident();
            }
            i++;
            if (c == '<') {
                if (i < s.length() && s.charAt(i) == '=') {
                    i++;
                    return new Token(TokenType.LTE, "<=", null);
                }
                return new Token(TokenType.LT, "<", null);
            }
            if (c == '>') {
                if (i < s.length() && s.charAt(i) == '=') {
                    i++;
                    return new Token(TokenType.GTE, ">=", null);
                }
                return new Token(TokenType.GT, ">", null);
            }
            if (c == '=') {
                if (i < s.length() && s.charAt(i) == '=') {
                    i++;
                    return new Token(TokenType.EQ, "==", null);
                }
                throw new IllegalStateException("Expected =");
            }
            if (c == '!') {
                if (i < s.length() && s.charAt(i) == '=') {
                    i++;
                    return new Token(TokenType.NEQ, "!=", null);
                }
                throw new IllegalStateException("Expected !=");
            }
            return switch (c) {
                case '+' -> new Token(TokenType.PLUS, "+", null);
                case '-' -> new Token(TokenType.MINUS, "-", null);
                case '*' -> new Token(TokenType.STAR, "*", null);
                case '/' -> new Token(TokenType.SLASH, "/", null);
                case '%' -> new Token(TokenType.PERCENT, "%", null);
                case '(' -> new Token(TokenType.LPAREN, "(", null);
                case ')' -> new Token(TokenType.RPAREN, ")", null);
                case ',' -> new Token(TokenType.COMMA, ",", null);
                default -> throw new IllegalStateException("Unexpected char: " + c);
            };
        }

        private void skipWs() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
                i++;
            }
        }

        private Token number() {
            int start = i;
            while (i < s.length() && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) {
                i++;
            }
            String t = s.substring(start, i);
            return new Token(TokenType.NUMBER, t, Double.parseDouble(t));
        }

        private Token ident() {
            int start = i++;
            while (i < s.length() && Character.isJavaIdentifierPart(s.charAt(i))) {
                i++;
            }
            return new Token(TokenType.IDENT, s.substring(start, i), null);
        }
    }

    private static final class Parser {
        private final Lexer lx;
        private final Map<String, Double> ctx;
        private Token cur;

        Parser(String f, Map<String, Double> ctx) {
            this.lx = new Lexer(f);
            this.ctx = ctx;
            advance();
        }

        void advance() {
            cur = lx.next();
        }

        void expect(TokenType t) throws FormulaException {
            if (cur.type != t) {
                throw new FormulaException("Expected " + t + " got " + cur.type);
            }
            advance();
        }

        Object parseExpr() throws FormulaException {
            return parseOr();
        }

        Object parseOr() throws FormulaException {
            Object left = parseAnd();
            while (cur.type == TokenType.IDENT && "or".equals(cur.text)) {
                advance();
                Object right = parseAnd();
                left = truth(asBool(left) || asBool(right));
            }
            return left;
        }

        Object parseAnd() throws FormulaException {
            Object left = parseNot();
            while (cur.type == TokenType.IDENT && "and".equals(cur.text)) {
                advance();
                Object right = parseNot();
                left = truth(asBool(left) && asBool(right));
            }
            return left;
        }

        Object parseNot() throws FormulaException {
            if (cur.type == TokenType.IDENT && "not".equals(cur.text)) {
                advance();
                return truth(!asBool(parseCmp()));
            }
            return parseCmp();
        }

        Object parseCmp() throws FormulaException {
            Object left = parseAdd();
            while (isCmp(cur)) {
                TokenType op = cur.type;
                advance();
                Object right = parseAdd();
                left = applyCmp(op, left, right);
            }
            return left;
        }

        private static boolean isCmp(Token t) {
            return t.type == TokenType.LT
                    || t.type == TokenType.LTE
                    || t.type == TokenType.GT
                    || t.type == TokenType.GTE
                    || t.type == TokenType.EQ
                    || t.type == TokenType.NEQ;
        }

        Object applyCmp(TokenType op, Object l, Object r) throws FormulaException {
            double a = asNum(l);
            double b = asNum(r);
            boolean res =
                    switch (op) {
                        case LT -> a < b;
                        case LTE -> a <= b;
                        case GT -> a > b;
                        case GTE -> a >= b;
                        case EQ -> a == b;
                        case NEQ -> a != b;
                        default -> throw new FormulaException("Bad cmp");
                    };
            return truth(res);
        }

        Object parseAdd() throws FormulaException {
            Object left = parseMul();
            while (cur.type == TokenType.PLUS || cur.type == TokenType.MINUS) {
                boolean add = cur.type == TokenType.PLUS;
                advance();
                Object right = parseMul();
                left = add ? num(asNum(left) + asNum(right)) : num(asNum(left) - asNum(right));
            }
            return left;
        }

        Object parseMul() throws FormulaException {
            Object left = parseUnary();
            while (cur.type == TokenType.STAR || cur.type == TokenType.SLASH || cur.type == TokenType.PERCENT) {
                TokenType op = cur.type;
                advance();
                Object right = parseUnary();
                double a = asNum(left);
                double b = asNum(right);
                left =
                        switch (op) {
                            case STAR -> num(a * b);
                            case SLASH -> {
                                if (b == 0.0) {
                                    throw new FormulaException("Division by zero in formula");
                                }
                                yield num(a / b);
                            }
                            case PERCENT -> num(a % b);
                            default -> throw new FormulaException("Bad mul");
                        };
            }
            return left;
        }

        Object parseUnary() throws FormulaException {
            if (cur.type == TokenType.MINUS) {
                advance();
                return num(-asNum(parseUnary()));
            }
            if (cur.type == TokenType.PLUS) {
                advance();
                return parseUnary();
            }
            return parsePrimary();
        }

        Object parsePrimary() throws FormulaException {
            if (cur.type == TokenType.NUMBER) {
                double v = cur.num;
                advance();
                return num(v);
            }
            if (cur.type == TokenType.IDENT) {
                String name = cur.text;
                advance();
                if ("true".equals(name)) {
                    return truth(true);
                }
                if ("false".equals(name)) {
                    return truth(false);
                }
                if (isFunc(name)) {
                    expect(TokenType.LPAREN);
                    List<Object> args = new ArrayList<>();
                    if (cur.type != TokenType.RPAREN) {
                        args.add(parseExpr());
                        while (cur.type == TokenType.COMMA) {
                            advance();
                            args.add(parseExpr());
                        }
                    }
                    expect(TokenType.RPAREN);
                    return applyFunc(name, args);
                }
                if (ctx.containsKey(name)) {
                    Double v = ctx.get(name);
                    if (v == null) {
                        throw new FormulaException("Metric " + name + " has no value for this period");
                    }
                    return num(v);
                }
                throw new FormulaException("Metric not available: " + name);
            }
            if (cur.type == TokenType.LPAREN) {
                advance();
                Object inner = parseExpr();
                expect(TokenType.RPAREN);
                return inner;
            }
            throw new FormulaException("Unexpected token " + cur.type);
        }

        boolean isFunc(String n) {
            return "abs".equals(n) || "round".equals(n) || "min".equals(n) || "max".equals(n);
        }

        Object applyFunc(String name, List<Object> args) throws FormulaException {
            return switch (name) {
                case "abs" -> {
                    if (args.size() != 1) {
                        throw new FormulaException("abs expects 1 arg");
                    }
                    yield num(Math.abs(asNum(args.get(0))));
                }
                case "round" -> {
                    if (args.size() != 1) {
                        throw new FormulaException("round expects 1 arg");
                    }
                    yield num(Math.round(asNum(args.get(0))));
                }
                case "min" -> {
                    if (args.isEmpty()) {
                        throw new FormulaException("min expects args");
                    }
                    double m = asNum(args.get(0));
                    for (int i = 1; i < args.size(); i++) {
                        m = Math.min(m, asNum(args.get(i)));
                    }
                    yield num(m);
                }
                case "max" -> {
                    if (args.isEmpty()) {
                        throw new FormulaException("max expects args");
                    }
                    double m = asNum(args.get(0));
                    for (int i = 1; i < args.size(); i++) {
                        m = Math.max(m, asNum(args.get(i)));
                    }
                    yield num(m);
                }
                default -> throw new FormulaException("Unsupported function: " + name);
            };
        }
    }

    private static Object num(double d) {
        return d;
    }

    private static Object truth(boolean b) {
        return b;
    }

    private static boolean asBool(Object o) throws FormulaException {
        if (o instanceof Boolean b) {
            return b;
        }
        if (o instanceof Number n) {
            return n.doubleValue() != 0.0;
        }
        throw new FormulaException("Expected boolean");
    }

    private static double asNum(Object o) throws FormulaException {
        if (o instanceof Number n) {
            return n.doubleValue();
        }
        if (o instanceof Boolean b) {
            return b ? 1.0 : 0.0;
        }
        throw new FormulaException("Expected number");
    }
}
