package de.tum.cit.aet.hephaestus.architecture;

import com.sun.source.tree.AnnotationTree;
import com.sun.source.tree.AssignmentTree;
import com.sun.source.tree.BinaryTree;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.CompoundAssignmentTree;
import com.sun.source.tree.ConditionalExpressionTree;
import com.sun.source.tree.ExpressionTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.LambdaExpressionTree;
import com.sun.source.tree.LiteralTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodInvocationTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.ParenthesizedTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.Tree.Kind;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.TreePath;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.TreeScanner;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import javax.lang.model.element.Modifier;
import org.jspecify.annotations.Nullable;

/**
 * Every SQL statement that Java code outside a query annotation writes down, as PostgreSQL receives it. Constants,
 * local variables with one value, {@code formatted} and both sides of a condition are joined. A statement with a part
 * that only the running code knows is kept by name.
 */
final class SqlTexts {
    /** More alternatives than this come from independent conditions, which no longer are statements to read one by one. */
    private static final int MOST_ALTERNATIVES = 64;

    private static final Pattern STATEMENT = Pattern.compile(
            "(?:\\s|--[^\\n]*\\n|/\\*.*?\\*/)*+(?:SELECT\\s|INSERT\\s+INTO\\s|UPDATE\\s|DELETE\\s+FROM\\s|MERGE\\s+INTO\\s"
                    + "|WITH(?:\\s+RECURSIVE)?\\s+\\w+[^\"]*?\\sAS\\b|VALUES\\s*\\().*",
            Pattern.DOTALL);
    private static final Set<String> QUERY_ANNOTATIONS = Set.of("Query", "NativeQuery");
    /** Hibernate reads these, and checks each of them only when it runs. */
    private static final Set<String> ENTITY_QUERIES =
            Set.of("createQuery", "createSelectionQuery", "createMutationQuery");

    private static final Set<String> RUNNERS =
            Set.of("sql", "createNativeQuery", "createNativeMutationQuery", "prepareStatement");
    private static final Set<String> SAME_TEXT = Set.of("formatted", "strip", "stripTrailing", "stripIndent", "trim");
    /** These compare or join a text and run nothing. */
    private static final Set<String> NOT_RUN =
            Set.of("append", "join", "equals", "startsWith", "contains", "warn", "info");

    /** @param texts each alternative of the statement, or nothing when the running code adds a part */
    record Statement(String name, List<String> texts, String source) {}

    /**
     * @param passedOn the calls that run a text of their caller, so the text is a statement elsewhere in this list
     * @param unread statements that a constant holds and no call was seen to read
     */
    record Found(List<Statement> statements, List<String> passedOn, List<String> unread) {}

    /** A text, and how each condition in it was decided: the same condition decides all parts of a statement alike. */
    private record Text(String text, Map<String, Boolean> decided) {
        static List<Text> of(String text) {
            return List.of(new Text(text, Map.of()));
        }

        /** This text before the other one, or nothing when their conditions exclude each other. */
        Stream<Text> then(Text next) {
            return with(text + next.text, next.decided);
        }

        Stream<Text> with(String whole, Map<String, Boolean> more) {
            var all = new HashMap<>(decided);
            for (var one : more.entrySet())
                if (!one.getValue()
                        .equals(Objects.requireNonNullElse(all.put(one.getKey(), one.getValue()), one.getValue())))
                    return Stream.empty();
            return Stream.of(new Text(whole, all));
        }
    }

    private record Row(List<String> values, Text all) {
        Stream<Row> with(Text value) {
            return all.then(value)
                    .map(next -> new Row(
                            Stream.concat(values.stream(), Stream.of(value.text()))
                                    .toList(),
                            next));
        }
    }

    private record Value(CompilationUnitTree unit, ClassTree type, ExpressionTree expression) {}

    private record Method(CompilationUnitTree unit, ClassTree type, MethodTree declaration) {}

    private final Map<String, List<Value>> constants = new HashMap<>();
    private final Map<String, List<Method>> methods = new HashMap<>();
    private final List<Statement> statements = new ArrayList<>();
    private final List<String> passedOn = new ArrayList<>();
    private final Map<ExpressionTree, String> definitions = new LinkedHashMap<>();
    private final Set<ExpressionTree> read = new HashSet<>();
    private boolean resolving;

    private SqlTexts() {}

    static Found in(List<CompilationUnitTree> units) {
        var texts = new SqlTexts();
        for (var unit : units) texts.readConstants(unit);
        for (var unit : units) texts.new Statements(unit).scan(unit, null);
        texts.definitions.keySet().removeAll(texts.read);
        return new Found(texts.statements, texts.passedOn, List.copyOf(texts.definitions.values()));
    }

    private void readConstants(CompilationUnitTree unit) {
        new TreePathScanner<Void, Void>() {
            @Override
            public Void visitVariable(VariableTree variable, Void unused) {
                if (getCurrentPath().getParentPath().getLeaf() instanceof ClassTree type
                        && variable.getInitializer() != null
                        && (type.getKind() == Kind.INTERFACE
                                || variable.getModifiers()
                                        .getFlags()
                                        .containsAll(Set.of(Modifier.STATIC, Modifier.FINAL))))
                    constants
                            .computeIfAbsent(type.getSimpleName() + "." + variable.getName(), key -> new ArrayList<>())
                            .add(new Value(unit, type, variable.getInitializer()));
                return super.visitVariable(variable, null);
            }

            @Override
            public Void visitMethod(MethodTree method, Void unused) {
                methods.computeIfAbsent(method.getName().toString(), key -> new ArrayList<>())
                        .add(new Method(
                                unit,
                                (ClassTree) getCurrentPath().getParentPath().getLeaf(),
                                method));
                return super.visitMethod(method, null);
            }
        }.scan(unit, null);
    }

    private static Set<String> declared(CompilationUnitTree unit, String variable) {
        var types = new HashSet<String>();
        new TreeScanner<Void, Void>() {
            @Override
            public Void visitVariable(VariableTree one, Void unused) {
                if (one.getName().contentEquals(variable) && one.getType() != null)
                    types.add(one.getType().toString());
                return super.visitVariable(one, null);
            }
        }.scan(unit, null);
        return types;
    }

    /** Whether the called method, of this class or of the declared type of a variable, makes a longer text of the argument. */
    private boolean joins(CompilationUnitTree unit, MethodInvocationTree call, Tree argument) {
        int position = call.getArguments().indexOf(argument);
        Set<String> owners = call.getMethodSelect() instanceof MemberSelectTree select
                ? declared(unit, select.getExpression().toString())
                : Set.of();
        var named = methods.getOrDefault(called(call), List.of()).stream()
                .filter(method -> method.declaration().getBody() != null)
                .filter(method -> call.getMethodSelect() instanceof IdentifierTree
                        ? method.unit() == unit
                        : owners.contains(method.type().getSimpleName().toString()))
                .map(Method::declaration)
                .filter(method ->
                        method.getParameters().size() == call.getArguments().size())
                .toList();
        return named.stream()
                .anyMatch(method -> Boolean.TRUE.equals(
                        new TreeScanner<Boolean, String>() {
                            @Override
                            public Boolean visitBinary(BinaryTree plus, String name) {
                                return plus.getKind() == Kind.PLUS
                                                && Stream.of(plus.getLeftOperand(), plus.getRightOperand())
                                                        .anyMatch(one ->
                                                                one.toString().equals(name))
                                        || Boolean.TRUE.equals(super.visitBinary(plus, name));
                            }

                            @Override
                            public Boolean visitMethodInvocation(MethodInvocationTree inner, String name) {
                                return Set.of("formatted", "append").contains(called(inner))
                                                && inner.getArguments().stream()
                                                        .anyMatch(one ->
                                                                one.toString().equals(name))
                                        || Boolean.TRUE.equals(super.visitMethodInvocation(inner, name));
                            }

                            @Override
                            public Boolean reduce(Boolean one, Boolean other) {
                                return Boolean.TRUE.equals(one) || Boolean.TRUE.equals(other);
                            }
                        }.scan(
                                method.getBody(),
                                method.getParameters().get(position).getName().toString())));
    }

    private final class Statements extends TreePathScanner<Void, Void> {
        private final CompilationUnitTree unit;
        private final Map<String, String> imported = new HashMap<>();

        Statements(CompilationUnitTree unit) {
            this.unit = unit;
            for (var used : unit.getImports())
                if (used.isStatic() && used.getQualifiedIdentifier() instanceof MemberSelectTree name) {
                    String owner = name.getExpression().toString();
                    imported.put(name.getIdentifier().toString(), owner.substring(owner.lastIndexOf('.') + 1));
                }
        }

        @Override
        public @Nullable Void visitImport(ImportTree used, Void unused) {
            return null;
        }

        @Override
        public Void visitAnnotation(AnnotationTree annotation, Void unused) {
            String name = annotation.getAnnotationType().toString();
            return QUERY_ANNOTATIONS.contains(name.substring(name.lastIndexOf('.') + 1))
                    ? null
                    : super.visitAnnotation(annotation, null);
        }

        @Override
        public Void visitLiteral(LiteralTree literal, Void unused) {
            if (literal.getKind() == Kind.STRING_LITERAL) text(getCurrentPath());
            return null;
        }

        @Override
        public Void visitIdentifier(IdentifierTree name, Void unused) {
            text(getCurrentPath());
            return null;
        }

        @Override
        public Void visitMemberSelect(MemberSelectTree name, Void unused) {
            text(getCurrentPath());
            return super.visitMemberSelect(name, null);
        }

        @Override
        public Void visitMethodInvocation(MethodInvocationTree call, Void unused) {
            if (RUNNERS.contains(called(call)) && !call.getArguments().isEmpty()) {
                var text = call.getArguments().getFirst();
                int before = statements.size();
                super.visitMethodInvocation(call, null);
                if (statements.size() == before) passedOn.add(name(getCurrentPath()) + ": " + text);
                return null;
            }
            return super.visitMethodInvocation(call, null);
        }

        /** Reads the whole expression once: from its first part. */
        private void text(TreePath start) {
            TreePath whole = start;
            while (true) {
                TreePath parent = whole.getParentPath();
                Tree above = parent.getLeaf();
                if (above instanceof BinaryTree plus && plus.getKind() == Kind.PLUS) {
                    if (plus.getLeftOperand() != whole.getLeaf()) return;
                } else if (above instanceof ConditionalExpressionTree choice) {
                    if (choice.getTrueExpression() != whole.getLeaf()) return;
                } else if (above instanceof MemberSelectTree select
                        && parent.getParentPath().getLeaf() instanceof MethodInvocationTree call
                        && call.getMethodSelect() == select
                        && SAME_TEXT.contains(select.getIdentifier().toString())) {
                    parent = parent.getParentPath();
                } else if (!(above instanceof ParenthesizedTree)) break;
                whole = parent;
            }
            Tree above = whole.getParentPath().getLeaf();
            // The name of a method, a type or an annotation holds no text.
            if (above instanceof MemberSelectTree) return;
            if (above instanceof MethodInvocationTree call
                    && (call.getMethodSelect() == whole.getLeaf() || NOT_RUN.contains(called(call)))) return;
            var first = resolve(start, (ExpressionTree) start.getLeaf(), new HashSet<>());
            if (first == null
                    || first.stream()
                            .noneMatch(part -> STATEMENT.matcher(part.text()).matches())) return;
            // A definition that only repeats a constant is no use of it.
            resolving = true;
            var texts = resolve(whole, (ExpressionTree) whole.getLeaf(), new HashSet<>());
            resolving = false;
            if (texts != null && above instanceof VariableTree kept) {
                // A call that names it reads it. A later change of a local variable is a part of the running code.
                if (!changed(whole, kept)) {
                    kept(whole, kept);
                    return;
                }
                texts = null;
            }
            // The receiver adds the rest of the statement.
            if (above instanceof NewClassTree
                    || above instanceof MethodInvocationTree call && joins(unit, call, whole.getLeaf())) texts = null;
            statements.add(new Statement(
                    name(whole),
                    texts == null
                            ? List.of()
                            : texts.stream().map(Text::text).distinct().toList(),
                    whole.getLeaf().toString()));
        }

        private boolean changed(TreePath at, VariableTree variable) {
            for (TreePath path = at; path != null; path = path.getParentPath())
                if (path.getLeaf() instanceof MethodTree) {
                    var local = new Local(variable.getName().toString());
                    local.scan(path, null);
                    return local.changed;
                }
            return false;
        }

        private void kept(TreePath at, VariableTree variable) {
            definitions.put(Objects.requireNonNull(variable.getInitializer()), name(at));
        }

        private @Nullable List<Text> resolve(TreePath at, ExpressionTree expression, Set<Tree> open) {
            return switch (expression) {
                case LiteralTree literal ->
                    literal.getValue() == null
                            ? null
                            : Text.of(literal.getValue().toString());
                case ParenthesizedTree inner -> resolve(at, inner.getExpression(), open);
                case BinaryTree plus
                when plus.getKind() == Kind.PLUS ->
                    joined(resolve(at, plus.getLeftOperand(), open), resolve(at, plus.getRightOperand(), open));
                case ConditionalExpressionTree choice -> {
                    var yes = resolve(at, choice.getTrueExpression(), open);
                    var no = resolve(at, choice.getFalseExpression(), open);
                    if (yes == null || no == null) yield null;
                    String condition = choice.getCondition().toString();
                    yield Stream.concat(
                                    yes.stream().flatMap(one -> one.with(one.text(), Map.of(condition, true))),
                                    no.stream().flatMap(one -> one.with(one.text(), Map.of(condition, false))))
                            .toList();
                }
                case IdentifierTree name -> named(at, name.getName().toString(), open);
                case MemberSelectTree name -> {
                    String owner = name.getExpression().toString();
                    yield constant(
                            owner.substring(owner.lastIndexOf('.') + 1),
                            name.getIdentifier().toString(),
                            open);
                }
                case MethodInvocationTree call
                when call.getMethodSelect() instanceof MemberSelectTree select ->
                    switch (select.getIdentifier().toString()) {
                        case "strip", "trim", "stripTrailing", "stripIndent" ->
                            call.getArguments().isEmpty() ? resolve(at, select.getExpression(), open) : null;
                        case "formatted" -> {
                            var formats = resolve(at, select.getExpression(), open);
                            List<Row> rows = List.of(new Row(List.of(), new Text("", Map.of())));
                            for (var argument : call.getArguments()) {
                                var values = resolve(at, argument, open);
                                if (formats == null || values == null) yield null;
                                rows = rows.stream()
                                        .flatMap(row -> values.stream().flatMap(row::with))
                                        .toList();
                            }
                            if (formats == null || formats.size() * rows.size() > MOST_ALTERNATIVES) yield null;
                            var texts = new ArrayList<Text>();
                            for (Text format : formats)
                                for (var row : rows)
                                    format.with(
                                                    format.text()
                                                            .replaceAll("%((?:\\d+\\$)?)d", "%$1s")
                                                            .formatted(
                                                                    row.values().toArray()),
                                                    row.all().decided())
                                            .forEach(texts::add);
                            yield texts;
                        }
                        default -> null;
                    };
                default -> null;
            };
        }

        private static @Nullable List<Text> joined(@Nullable List<Text> left, @Nullable List<Text> right) {
            if (left == null || right == null || left.size() * right.size() > MOST_ALTERNATIVES) return null;
            return left.stream()
                    .flatMap(start -> right.stream().flatMap(start::then))
                    .toList();
        }

        private @Nullable List<Text> named(TreePath at, String name, Set<Tree> open) {
            for (TreePath path = at; path != null; path = path.getParentPath()) {
                if (path.getLeaf() instanceof LambdaExpressionTree lambda
                        && lambda.getParameters().stream()
                                .anyMatch(one -> one.getName().contentEquals(name))) return null;
                if (path.getLeaf() instanceof MethodTree method) {
                    if (method.getParameters().stream()
                            .anyMatch(one -> one.getName().contentEquals(name))) return null;
                    var local = new Local(name);
                    local.scan(path, null);
                    if (local.declared > 0) {
                        if (local.declared > 1 || local.changed || local.value == null || !open.add(local.value))
                            return null;
                        if (resolving) read.add(local.value);
                        var value = resolve(new TreePath(path, local.value), local.value, open);
                        open.remove(local.value);
                        return value;
                    }
                }
                if (path.getLeaf() instanceof ClassTree type) {
                    var value = constant(type.getSimpleName().toString(), name, open);
                    if (value != null) return value;
                }
            }
            String owner = imported.get(name);
            return owner == null ? null : constant(owner, name, open);
        }

        private @Nullable List<Text> constant(String owner, String name, Set<Tree> open) {
            var found = constants.get(owner + "." + name);
            if (found == null || found.size() != 1 || !open.add(found.getFirst().expression())) return null;
            var value = found.getFirst();
            if (resolving) read.add(value.expression());
            var reader = value.unit() == unit ? this : new Statements(value.unit());
            var at = Objects.requireNonNull(TreePath.getPath(value.unit(), value.type()));
            var text = reader.resolve(at, value.expression(), open);
            open.remove(value.expression());
            return text;
        }
    }

    /** One local variable: how often it is declared in a method, and whether anything else gives it a value. */
    private static final class Local extends TreePathScanner<Void, Void> {
        private final String name;
        private int declared;
        private boolean changed;
        private @Nullable ExpressionTree value;

        Local(String name) {
            this.name = name;
        }

        @Override
        public Void visitVariable(VariableTree variable, Void unused) {
            if (variable.getName().contentEquals(name)) {
                declared++;
                value = variable.getInitializer();
            }
            return super.visitVariable(variable, null);
        }

        @Override
        public Void visitAssignment(AssignmentTree assignment, Void unused) {
            changed |= assignment.getVariable().toString().equals(name);
            return super.visitAssignment(assignment, null);
        }

        @Override
        public Void visitCompoundAssignment(CompoundAssignmentTree assignment, Void unused) {
            changed |= assignment.getVariable().toString().equals(name);
            return super.visitCompoundAssignment(assignment, null);
        }
    }

    private static String called(MethodInvocationTree call) {
        String name = call.getMethodSelect().toString();
        return name.substring(name.lastIndexOf('.') + 1);
    }

    private static String name(TreePath at) {
        return type(at) + "." + member(at);
    }

    private static String type(TreePath at) {
        var names = new ArrayList<String>();
        for (TreePath path = at; path != null; path = path.getParentPath())
            if (path.getLeaf() instanceof ClassTree type
                    && !type.getSimpleName().isEmpty())
                names.addFirst(type.getSimpleName().toString());
        return at.getCompilationUnit().getPackageName() + "." + String.join("$", names);
    }

    private static String member(TreePath at) {
        String member = "";
        for (TreePath path = at; path != null; path = path.getParentPath()) {
            if (path.getLeaf() instanceof MethodTree method)
                return method.getName().toString();
            if (path.getLeaf() instanceof VariableTree field)
                member = field.getName().toString();
            if (path.getLeaf() instanceof ClassTree) return member;
        }
        return member;
    }
}
