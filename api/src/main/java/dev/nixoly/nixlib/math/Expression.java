package dev.nixoly.nixlib.math;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.ToDoubleFunction;

public final class Expression {

    private final String source;
    private final Node root;
    private final String[] variables;

    private Expression(String source, Node root, String[] variables) {
        this.source = source;
        this.root = root;
        this.variables = variables;
    }

    public static Expression compile(String source) {
        if (source == null || source.isBlank()) {
            throw new IllegalArgumentException("expression is empty");
        }
        Parser parser = new Parser(source);
        Node root = parser.parse();
        return new Expression(source, root, parser.variables.keySet().toArray(new String[0]));
    }

    public static boolean isValid(String source) {
        try {
            compile(source);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public double evaluate() {
        if (variables.length > 0) {
            throw new IllegalArgumentException("expression needs variables " + variables());
        }
        return root.eval(new double[0]);
    }

    public double evaluate(ToDoubleFunction<String> resolver) {
        double[] values = new double[variables.length];
        for (int i = 0; i < values.length; i++) {
            values[i] = resolver.applyAsDouble(variables[i]);
        }
        return root.eval(values);
    }

    public double evaluate(Map<String, ? extends Number> values) {
        return evaluate(name -> {
            Number value = values.get(name);
            if (value == null) {
                throw new IllegalArgumentException("no value for variable " + name + " in " + source);
            }
            return value.doubleValue();
        });
    }

    public boolean test(ToDoubleFunction<String> resolver) {
        return evaluate(resolver) != 0.0;
    }

    public Set<String> variables() {
        return Collections.unmodifiableSet(new LinkedHashSet<>(List.of(variables)));
    }

    public boolean isConstant() {
        return root instanceof Const;
    }

    public String source() {
        return source;
    }

    @Override
    public String toString() {
        return source;
    }

    private interface Node {
        double eval(double[] vars);
    }

    private record Const(double value) implements Node {
        public double eval(double[] vars) {
            return value;
        }
    }

    private record Var(int index) implements Node {
        public double eval(double[] vars) {
            return vars[index];
        }
    }

    private record Unary(char op, Node operand) implements Node {
        public double eval(double[] vars) {
            double v = operand.eval(vars);
            return op == '-' ? -v : (v == 0.0 ? 1.0 : 0.0);
        }
    }

    private record Binary(char op, Node left, Node right) implements Node {
        public double eval(double[] vars) {
            if (op == '&') {
                return left.eval(vars) != 0.0 && right.eval(vars) != 0.0 ? 1.0 : 0.0;
            }
            if (op == '|') {
                return left.eval(vars) != 0.0 || right.eval(vars) != 0.0 ? 1.0 : 0.0;
            }
            double a = left.eval(vars);
            double b = right.eval(vars);
            return switch (op) {
                case '+' -> a + b;
                case '-' -> a - b;
                case '*' -> a * b;
                case '/' -> a / b;
                case '%' -> a % b;
                case '^' -> Math.pow(a, b);
                case '<' -> a < b ? 1.0 : 0.0;
                case 'L' -> a <= b ? 1.0 : 0.0;
                case '>' -> a > b ? 1.0 : 0.0;
                case 'G' -> a >= b ? 1.0 : 0.0;
                case '=' -> a == b ? 1.0 : 0.0;
                case 'N' -> a != b ? 1.0 : 0.0;
                default -> throw new IllegalStateException(String.valueOf(op));
            };
        }
    }

    private record Call(String name, Node[] args) implements Node {
        public double eval(double[] vars) {
            switch (name) {
                case "min": {
                    double out = args[0].eval(vars);
                    for (int i = 1; i < args.length; i++) out = Math.min(out, args[i].eval(vars));
                    return out;
                }
                case "max": {
                    double out = args[0].eval(vars);
                    for (int i = 1; i < args.length; i++) out = Math.max(out, args[i].eval(vars));
                    return out;
                }
                default:
                    break;
            }
            double a = args.length > 0 ? args[0].eval(vars) : 0.0;
            return switch (name) {
                case "abs" -> Math.abs(a);
                case "floor" -> Math.floor(a);
                case "ceil" -> Math.ceil(a);
                case "round" -> args.length == 1 ? Math.rint(a) : roundTo(a, (int) args[1].eval(vars));
                case "sqrt" -> Math.sqrt(a);
                case "cbrt" -> Math.cbrt(a);
                case "pow" -> Math.pow(a, args[1].eval(vars));
                case "log" -> Math.log(a);
                case "log10" -> Math.log10(a);
                case "exp" -> Math.exp(a);
                case "sin" -> Math.sin(a);
                case "cos" -> Math.cos(a);
                case "tan" -> Math.tan(a);
                case "signum" -> Math.signum(a);
                case "clamp" -> Math.max(args[1].eval(vars), Math.min(args[2].eval(vars), a));
                case "random" -> random(vars, a);
                default -> throw new IllegalStateException(name);
            };
        }

        private double random(double[] vars, double first) {
            double roll = ThreadLocalRandom.current().nextDouble();
            return switch (args.length) {
                case 0 -> roll;
                case 1 -> roll * first;
                default -> first + roll * (args[1].eval(vars) - first);
            };
        }

        private static double roundTo(double value, int places) {
            double scale = Math.pow(10, Math.max(0, Math.min(places, 12)));
            return Math.rint(value * scale) / scale;
        }
    }

    private static final String[] COMPARISONS = {"<=", ">=", "==", "!=", "<", ">"};
    private static final char[] COMPARISON_CODES = {'L', 'G', '=', 'N', '<', '>'};

    private static final Map<String, int[]> FUNCTIONS = Map.ofEntries(
            Map.entry("abs", new int[]{1, 1}),
            Map.entry("floor", new int[]{1, 1}),
            Map.entry("ceil", new int[]{1, 1}),
            Map.entry("round", new int[]{1, 2}),
            Map.entry("sqrt", new int[]{1, 1}),
            Map.entry("cbrt", new int[]{1, 1}),
            Map.entry("pow", new int[]{2, 2}),
            Map.entry("log", new int[]{1, 1}),
            Map.entry("log10", new int[]{1, 1}),
            Map.entry("exp", new int[]{1, 1}),
            Map.entry("sin", new int[]{1, 1}),
            Map.entry("cos", new int[]{1, 1}),
            Map.entry("tan", new int[]{1, 1}),
            Map.entry("signum", new int[]{1, 1}),
            Map.entry("clamp", new int[]{3, 3}),
            Map.entry("min", new int[]{1, Integer.MAX_VALUE}),
            Map.entry("max", new int[]{1, Integer.MAX_VALUE}),
            Map.entry("random", new int[]{0, 2}));

    private static final class Parser {

        private final String text;
        private final Map<String, Integer> variables = new LinkedHashMap<>();
        private int pos;

        Parser(String text) {
            this.text = text;
        }

        Node parse() {
            Node node = or();
            skipSpaces();
            if (pos < text.length()) {
                throw error("unexpected '" + text.charAt(pos) + "'");
            }
            return node;
        }

        private Node or() {
            Node left = and();
            while (take("||")) {
                left = fold(new Binary('|', left, and()));
            }
            return left;
        }

        private Node and() {
            Node left = comparison();
            while (take("&&")) {
                left = fold(new Binary('&', left, comparison()));
            }
            return left;
        }

        private Node comparison() {
            Node left = additive();
            for (int i = 0; i < COMPARISONS.length; i++) {
                if (take(COMPARISONS[i])) {
                    return fold(new Binary(COMPARISON_CODES[i], left, additive()));
                }
            }
            return left;
        }

        private Node additive() {
            Node left = multiplicative();
            while (true) {
                if (take("+")) {
                    left = fold(new Binary('+', left, multiplicative()));
                } else if (take("-")) {
                    left = fold(new Binary('-', left, multiplicative()));
                } else {
                    return left;
                }
            }
        }

        private Node multiplicative() {
            Node left = unary();
            while (true) {
                if (take("*")) {
                    left = fold(new Binary('*', left, unary()));
                } else if (take("/")) {
                    left = fold(new Binary('/', left, unary()));
                } else if (take("%")) {
                    left = fold(new Binary('%', left, unary()));
                } else {
                    return left;
                }
            }
        }

        private Node unary() {
            if (take("-")) {
                return fold(new Unary('-', unary()));
            }
            if (take("+")) {
                return unary();
            }
            skipSpaces();
            if (pos < text.length() && text.charAt(pos) == '!' && !text.startsWith("!=", pos)) {
                pos++;
                return fold(new Unary('!', unary()));
            }
            return power();
        }

        private Node power() {
            Node base = primary();
            if (take("^")) {
                return fold(new Binary('^', base, unary()));
            }
            return base;
        }

        private Node primary() {
            skipSpaces();
            if (pos >= text.length()) {
                throw error("unexpected end");
            }
            char c = text.charAt(pos);
            if (c == '(') {
                pos++;
                Node inner = or();
                expect(')');
                return inner;
            }
            if (Character.isDigit(c) || c == '.') {
                return number();
            }
            if (c == '%') {
                int end = text.indexOf('%', pos + 1);
                if (end < 0) {
                    throw error("unclosed placeholder");
                }
                String name = text.substring(pos, end + 1);
                pos = end + 1;
                return variable(name);
            }
            if (Character.isLetter(c) || c == '_') {
                int start = pos;
                while (pos < text.length() && isNameChar(text.charAt(pos))) {
                    pos++;
                }
                String name = text.substring(start, pos);
                skipSpaces();
                if (pos < text.length() && text.charAt(pos) == '(') {
                    pos++;
                    return call(name);
                }
                return switch (name) {
                    case "pi", "PI" -> new Const(Math.PI);
                    case "e", "E" -> new Const(Math.E);
                    case "true" -> new Const(1.0);
                    case "false" -> new Const(0.0);
                    default -> variable(name);
                };
            }
            throw error("unexpected '" + c + "'");
        }

        private Node call(String name) {
            int[] arity = FUNCTIONS.get(name);
            if (arity == null) {
                throw error("unknown function " + name);
            }
            List<Node> args = new ArrayList<>(2);
            skipSpaces();
            if (pos < text.length() && text.charAt(pos) == ')') {
                pos++;
            } else {
                do {
                    args.add(or());
                } while (take(","));
                expect(')');
            }
            if (args.size() < arity[0] || args.size() > arity[1]) {
                throw error(name + " takes " + (arity[0] == arity[1] ? arity[0] : arity[0] + ".." + arity[1])
                        + " arguments, got " + args.size());
            }
            Call node = new Call(name, args.toArray(new Node[0]));
            return name.equals("random") ? node : fold(node);
        }

        private Node number() {
            int start = pos;
            while (pos < text.length() && (Character.isDigit(text.charAt(pos)) || text.charAt(pos) == '.' || text.charAt(pos) == '_')) {
                pos++;
            }
            if (pos < text.length() && (text.charAt(pos) == 'e' || text.charAt(pos) == 'E')
                    && pos + 1 < text.length() && (Character.isDigit(text.charAt(pos + 1)) || text.charAt(pos + 1) == '-')) {
                pos += 2;
                while (pos < text.length() && Character.isDigit(text.charAt(pos))) {
                    pos++;
                }
            }
            String raw = text.substring(start, pos).replace("_", "");
            try {
                return new Const(Double.parseDouble(raw));
            } catch (NumberFormatException e) {
                pos = start;
                throw error("bad number '" + raw + "'");
            }
        }

        private Node variable(String name) {
            return new Var(variables.computeIfAbsent(name, k -> variables.size()));
        }

        private static boolean isNameChar(char c) {
            return Character.isLetterOrDigit(c) || c == '_' || c == '.';
        }

        private boolean take(String token) {
            skipSpaces();
            if (text.startsWith(token, pos)) {
                pos += token.length();
                return true;
            }
            return false;
        }

        private void expect(char c) {
            skipSpaces();
            if (pos >= text.length() || text.charAt(pos) != c) {
                throw error("expected '" + c + "'");
            }
            pos++;
        }

        private void skipSpaces() {
            while (pos < text.length() && Character.isWhitespace(text.charAt(pos))) {
                pos++;
            }
        }

        private IllegalArgumentException error(String message) {
            return new IllegalArgumentException(message + " at position " + (pos + 1) + " in '" + text + "'");
        }

        private static Node fold(Node node) {
            boolean constant;
            if (node instanceof Unary u) {
                constant = u.operand() instanceof Const;
            } else if (node instanceof Binary b) {
                constant = b.left() instanceof Const && b.right() instanceof Const;
            } else if (node instanceof Call c) {
                constant = allConst(c.args());
            } else {
                constant = false;
            }
            return constant ? new Const(node.eval(new double[0])) : node;
        }

        private static boolean allConst(Node[] nodes) {
            for (Node node : nodes) {
                if (!(node instanceof Const)) {
                    return false;
                }
            }
            return true;
        }
    }
}
