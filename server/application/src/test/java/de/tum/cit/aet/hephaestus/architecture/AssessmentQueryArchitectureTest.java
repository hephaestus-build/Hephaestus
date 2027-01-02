package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAnnotation;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMember;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.properties.HasAnnotations;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.mentoring.conversations.AssessmentSqlFixture;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.RawCheckAccess;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.StringEntry;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class AssessmentQueryArchitectureTest extends HephaestusArchitectureTest {
    static final DescribedPredicate<JavaClass> CONSUMER = MentoringModules.CODE
            // Feedback and provenance moved under conversations. They produce the assessment that a conversation reads.
            .or(resideInAnyPackage("..conversation..", "..mentoring.conversations..", "..mentoring.sessions.web..")
                    .and(not(resideInAnyPackage(
                            "..mentoring.conversations.feedback..", "..mentoring.conversations.provenance.."))))
            .or(assignableTo(ItemParts.class));

    private static final Pattern READ = Pattern.compile("\\b(?:from|join|table|update)\\b", Pattern.CASE_INSENSITIVE);
    private static final String SQL_NAME = "\"?[a-z_][a-z0-9_]*\"?";
    private static final String QUALIFIED_NAME = "(?:" + SQL_NAME + "\\s*\\.\\s*)*" + SQL_NAME;
    private static final Pattern RELATION = Pattern.compile(
            "\\s*(?:\\(\\s*)*+(?!(?:select|with|values|lateral)\\b)"
                    + "(?:only\\s*\\(\\s*(?<wrapped>" + QUALIFIED_NAME + ")\\s*\\)"
                    + "|(?:(?:only|fetch)\\s+)?(?<table>" + QUALIFIED_NAME + "))"
                    + "(?:\\s+(?:as\\s+)?(?!(?:on|where|join|left|right|full|inner|cross|natural|outer"
                    + "|group|order|union|having|limit|offset|fetch|for|using|set|returning|intersect|except)\\b)"
                    + "(?<alias>" + SQL_NAME + "))?\\s*(?<comma>,)?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern QUERY_START = Pattern.compile(
            "\\A[\\s(]*(?:select|with|from|table|insert|update|delete|merge)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern IDENTIFIER = Pattern.compile("[a-z_][a-z0-9_]*", Pattern.CASE_INSENSITIVE);
    private static final String QUOTED_IDENTIFIER = "\"[^\"]*+(?:\"\"[^\"]*+)*+\"";
    private static final Pattern SQL_TOKEN =
            Pattern.compile(QUOTED_IDENTIFIER + "|" + IDENTIFIER.pattern() + "|\\S", Pattern.CASE_INSENSITIVE);
    private static final Pattern AS_DECLARATION = Pattern.compile(
            "'(?:[^']|'')*'|" + QUOTED_IDENTIFIER + "|\\b(as\\s+(?:" + QUOTED_IDENTIFIER + "|" + IDENTIFIER.pattern()
                    + "))",
            Pattern.CASE_INSENSITIVE);
    private static final Map<JavaClass, List<String>> LITERAL_QUERIES = new ConcurrentHashMap<>();
    private static final Map<String, Boolean> ANNOTATED_TEXTS = new ConcurrentHashMap<>();

    private static final Map<String, CheckColumns> CHECK_RELATIONS = classes.stream()
            .filter(type -> type.isAnnotatedWith(RawCheckAccess.class) && type.isAnnotatedWith(Entity.class))
            .flatMap(type -> relationNames(type).map(name -> Map.entry(name, checkColumns(type))))
            .collect(Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue, CheckColumns::merge));

    // A qualified provider table can share a name with an assessment (github.review and public.review).
    // Only a known mapping disambiguates it. Unqualified names and unknown schemas keep the conservative check.
    private static final Map<String, Boolean> SCHEMA_TABLES = classes.stream()
            .filter(type -> type.isAnnotatedWith(Entity.class) && type.isAnnotatedWith(Table.class))
            .filter(type -> !type.getAnnotationOfType(Table.class).schema().isBlank())
            .collect(Collectors.toUnmodifiableMap(
                    type -> {
                        var table = type.getAnnotationOfType(Table.class);
                        return sqlName(table.schema() + "." + table.name());
                    },
                    type -> type.isAnnotatedWith(RawCheckAccess.class),
                    Boolean::logicalOr));

    private record CheckColumns(Set<String> fields, Set<String> metadata) {
        private static final CheckColumns NONE = new CheckColumns(Set.of(), Set.of());

        CheckColumns merge(CheckColumns other) {
            var combined =
                    Stream.concat(fields.stream(), other.fields.stream()).collect(Collectors.toUnmodifiableSet());
            var shared = metadata.stream().filter(other.metadata()::contains).collect(Collectors.toUnmodifiableSet());
            return new CheckColumns(combined, shared);
        }

        boolean isRestricted(String name) {
            return fields.contains(name) && !metadata.contains(name);
        }
    }

    private record QueryBlock(
            int projection, int depth, @Nullable QueryBlock parent, Map<String, CheckColumns> bindings) {
        @Nullable
        CheckColumns columnsOf(String alias) {
            var own = bindings.get(alias);
            return own != null || parent == null ? own : parent.columnsOf(alias);
        }

        boolean hasColumn(String name) {
            return bindings.values().stream().anyMatch(columns -> columns.isRestricted(name))
                    || (parent != null && parent.hasColumn(name));
        }
    }

    private static Stream<String> relationNames(JavaClass type) {
        return Stream.of(
                        type.getSimpleName(),
                        type.getAnnotationOfType(Entity.class).name(),
                        type.isAnnotatedWith(Table.class)
                                ? type.getAnnotationOfType(Table.class).name()
                                : "")
                .filter(name -> !name.isBlank())
                .map(name -> name.replace("\"", "").toLowerCase(Locale.ROOT));
    }

    private static CheckColumns checkColumns(JavaClass type) {
        var fields = type.getFields().stream()
                .filter(field -> !field.getModifiers().contains(JavaModifier.STATIC))
                .filter(field -> !field.isAnnotatedWith(Transient.class))
                .toList();
        return new CheckColumns(
                fields.stream()
                        .flatMap(AssessmentQueryArchitectureTest::columnNames)
                        .collect(Collectors.toUnmodifiableSet()),
                fields.stream()
                        .filter(field -> field.isAnnotatedWith(RawCheckAccess.Metadata.class))
                        .flatMap(AssessmentQueryArchitectureTest::columnNames)
                        .collect(Collectors.toUnmodifiableSet()));
    }

    private static Stream<String> columnNames(JavaField field) {
        return Stream.of(
                        field.getName(),
                        field.isAnnotatedWith(Column.class)
                                ? field.getAnnotationOfType(Column.class).name()
                                : "")
                .filter(name -> !name.isBlank())
                .map(name -> name.replace("\"", "").toLowerCase(Locale.ROOT));
    }

    @Test
    void shouldReadNoCheckTableFromAMentoringQuery() {
        assertThat(queriesFrom(classes.stream())).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
        "problem,workspace_id",
        "review_check,explanation",
        "review_check,warrants",
        "review_check,example_note",
        "finding,severity",
        "evidence,quote",
        "review_check,coverage",
        "evaluation_case,note",
        "evaluation_case,dependencies",
        "evaluation_case,runtime_case",
        "review,report",
        "review_practice,reason",
        "review_item,reason",
        "review_item,detail"
    })
    void shouldRejectRawFieldsAndRelations(String table, String field) {
        assertThat(readsChecks("SELECT t." + field + " FROM " + table + " t")).isTrue();
    }

    @Test
    void distinguishesProviderReviewsFromAssessmentsInTheSameQuery() {
        assertThat(readsChecks("SELECT r.state FROM github.review r")).isFalse();
        assertThat(readsChecks("SELECT r.* FROM \"github\" . \"review\" r")).isFalse();
        assertThat(readsChecks("SELECT r.report FROM public.review r")).isTrue();
        assertThat(readsChecks("SELECT r.report FROM other.review r")).isTrue();
        assertThat(readsChecks("SELECT r.report FROM github.review g JOIN public.review r ON r.workspace_id=g.id"))
                .isTrue();
        assertThat(readsChecks("SELECT g.state FROM github.review g JOIN public.review r ON r.workspace_id=g.id"))
                .isFalse();
    }

    @Test
    void shouldRejectAConversationQueryThatReadsCheckTextDirectly() {
        var fixture = new ClassFileImporter()
                .importClasses(
                        AssessmentSqlFixture.class,
                        AssessmentSqlFixture.HistoryRow.class,
                        AssessmentSqlFixture.NestedQueries.class);
        assertThat(queriesFrom(fixture.stream()))
                .hasSize(39)
                .anySatisfy(query -> assertThat(query).contains("summaries("))
                .anySatisfy(query -> assertThat(query).contains("summariesByEntity("))
                .anySatisfy(query -> assertThat(query).contains("reportByEntity("))
                .anySatisfy(query -> assertThat(query).contains("aliasedReview("))
                .anySatisfy(query -> assertThat(query).contains("implicitlyAliasedCheck("))
                .anySatisfy(query -> assertThat(query).contains("castReview("))
                .anySatisfy(query -> assertThat(query).contains("hasNegativeOutcome("))
                .anySatisfy(query -> assertThat(query).contains("jsonReview("))
                .anySatisfy(query -> assertThat(query).contains("wholeReview("))
                .anySatisfy(query -> assertThat(query).contains("wholeReviewAfterAll("))
                .anySatisfy(query -> assertThat(query).contains("wholeReviewInCommaJoin("))
                .anySatisfy(query -> assertThat(query).contains("reportAfterQuotedComment("))
                .anySatisfy(query -> assertThat(query).contains("reportFromOnlyRelation("))
                .anySatisfy(query -> assertThat(query).contains("reportFromDerivedRelation("))
                .anySatisfy(query -> assertThat(query).contains("reviewTable("))
                .anySatisfy(query -> assertThat(query).contains("groupedJoinReport("))
                .anySatisfy(query -> assertThat(query).contains("distinctWholeReview("))
                .anySatisfy(query -> assertThat(query).contains("mixedWholeReview("))
                .anySatisfy(query -> assertThat(query).contains("countChecks("))
                .anySatisfy(query -> assertThat(query).contains("countNestedChecks("))
                .anySatisfy(query -> assertThat(query).contains("checkExists("))
                .anySatisfy(query -> assertThat(query).contains("checkPractice("))
                .anySatisfy(query -> assertThat(query).contains("reviewStatus("))
                .anySatisfy(query -> assertThat(query).contains("aggregatedReview("))
                .anySatisfy(query -> assertThat(query).contains("runtimePinText("))
                .anySatisfy(query -> assertThat(query).contains("exampleNotes("))
                .anySatisfy(query -> assertThat(query).contains("sourceKinds("))
                .anySatisfy(query -> assertThat(query).contains("recordedStopReason("))
                .anySatisfy(query -> assertThat(query).contains("arrayOfReviews("))
                .anySatisfy(query -> assertThat(query).contains("conditionalReview("))
                .anySatisfy(query -> assertThat(query).contains("schemaQualifiedReport("))
                .anySatisfy(query -> assertThat(query).contains("reportProperty("))
                .anySatisfy(query -> assertThat(query).contains("correlatedReport("))
                .anySatisfy(query -> assertThat(query).contains("checkIds("))
                .anySatisfy(query -> assertThat(query).contains("markReasons("))
                .anySatisfy(query -> assertThat(query).contains("INSERT INTO", "j.report"))
                .anySatisfy(query -> assertThat(query).contains("HistoryRow.summary"))
                .anySatisfy(query -> assertThat(query).contains("NestedQueries"))
                .anySatisfy(query -> assertThat(query).contains("j.report AS stored_report", "review"))
                .noneSatisfy(query -> assertThat(query).contains("workspaceAliasedAsReport("))
                .noneSatisfy(query -> assertThat(query).contains("workspaceAliasedAsQualifier("))
                .noneSatisfy(query -> assertThat(query).contains("workspaceWithLiteralLabel("))
                .noneSatisfy(query -> assertThat(query).contains("workspaceInCommaJoin("))
                .noneSatisfy(query -> assertThat(query).contains("workspaceFromOnlyRelation("))
                .noneSatisfy(query -> assertThat(query).contains("workspaceFromDerivedRelation("))
                .noneSatisfy(query -> assertThat(query).contains("workspaceWithUnrelatedWildcard("))
                .noneSatisfy(query -> assertThat(query).contains("workspaceWithUnrelatedReport("))
                .noneSatisfy(query -> assertThat(query).contains("workspaceWithShadowedAlias("))
                .noneSatisfy(query -> assertThat(query).contains("workspaceWithReportParameter("))
                .noneSatisfy(query -> assertThat(query).contains("countBoardReviews("))
                .noneSatisfy(query -> assertThat(query).contains("SELECT j.workspace_id FROM review "));
    }

    private static List<String> queriesFrom(Stream<JavaClass> scope) {
        return scope.filter(CONSUMER)
                .flatMap(type -> Stream.concat(
                        annotatedQueriesFrom(type),
                        literals(type).stream().map(query -> type.getName() + ": " + query)))
                .toList();
    }

    private static Stream<String> annotatedQueriesFrom(JavaClass type) {
        var types = Stream.of(type)
                .filter(AssessmentQueryArchitectureTest::readsCheckQuery)
                .map(JavaClass::getName);
        var members = type.getMembers().stream()
                .filter(AssessmentQueryArchitectureTest::readsCheckQuery)
                .map(JavaMember::getFullName);
        return Stream.concat(types, members);
    }

    static boolean readsCheckQuery(HasAnnotations<?> declaration) {
        return declaration.getAnnotations().stream().anyMatch(AssessmentQueryArchitectureTest::includesCheckSql);
    }

    private static boolean includesCheckSql(Object value) {
        return switch (value) {
            case String sql -> ANNOTATED_TEXTS.computeIfAbsent(sql, AssessmentQueryArchitectureTest::readsChecks);
            case JavaAnnotation<?> nested ->
                nested.getProperties().values().stream().anyMatch(AssessmentQueryArchitectureTest::includesCheckSql);
            case Object[] values -> Arrays.stream(values).anyMatch(AssessmentQueryArchitectureTest::includesCheckSql);
            default -> false;
        };
    }

    static boolean containsCheckSql(JavaClass type) {
        return type.getPackageName().startsWith(BASE_PACKAGE + ".")
                && (!literals(type).isEmpty()
                        || readsCheckQuery(type)
                        || type.getFields().stream().anyMatch(AssessmentQueryArchitectureTest::readsCheckQuery));
    }

    private static List<String> literals(JavaClass type) {
        return type.getSource().isEmpty()
                ? List.of()
                : LITERAL_QUERIES.computeIfAbsent(type, AssessmentQueryArchitectureTest::literalQueriesFrom);
    }

    private static List<String> literalQueriesFrom(JavaClass type) {
        var source = type.getSource().orElseThrow().getUri();
        List<String> literals = new ArrayList<>();
        try (var bytes = source.toURL().openStream()) {
            for (var entry : ClassFile.of().parse(bytes.readAllBytes()).constantPool()) {
                if (entry instanceof StringEntry literal) literals.add(literal.stringValue());
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return literals.stream()
                .map(SourceSql::normalized)
                .filter(value -> QUERY_START.matcher(value).find())
                .filter(AssessmentQueryArchitectureTest::readsChecks)
                .toList();
    }

    private static boolean readsChecks(String query) {
        query = SourceSql.normalized(query);
        var matches = SQL_TOKEN.matcher(query).results().toList();
        var tokens = matches.stream()
                .map(token -> token.group().toLowerCase(Locale.ROOT))
                .toList();
        boolean implicitSelect = tokens.stream()
                .filter(token -> !token.equals("("))
                .findFirst()
                .filter("from"::equals)
                .isPresent();
        // Parentheses inherit their scope. A SELECT creates a query block with its own relations.
        var blocks = new ArrayDeque<QueryBlock>();
        blocks.push(new QueryBlock(-1, 1, null, new HashMap<>()));
        var blockAt = new HashMap<Integer, QueryBlock>();
        for (int index = 0; index < tokens.size(); index++) {
            switch (tokens.get(index)) {
                case "(" -> blocks.push(blocks.element());
                case ")" -> {
                    if (blocks.size() > 1) blocks.pop();
                }
                case "select" -> {
                    int depth = blocks.size();
                    var inherited = blocks.pop();
                    blocks.push(new QueryBlock(
                            index,
                            depth,
                            inherited.depth() == depth ? inherited.parent() : inherited,
                            new HashMap<>()));
                }
                default -> {}
            }
            blockAt.put(matches.get(index).start(), blocks.element());
        }
        // Erase declared labels and relation names. A remaining bare alias denotes the whole row in an expression.
        var expressions = AS_DECLARATION
                .matcher(query)
                .replaceAll(match -> match.group(1) == null
                        ? Matcher.quoteReplacement(match.group())
                        : " ".repeat(match.group().length()))
                .toCharArray();
        var reads = READ.matcher(query);
        var relation = RELATION.matcher(query);
        boolean protectedRelation = false;
        while (reads.find()) {
            var block = blockAt.get(reads.start());
            if (block == null) continue;
            int start = reads.end();
            while (relation.region(start, query.length()).lookingAt()) {
                String qualified = relation.group("wrapped");
                if (qualified == null) qualified = relation.group("table");
                String name = sqlName(qualified.substring(qualified.lastIndexOf('.') + 1));
                String alias = relation.group("alias");
                var columns = CHECK_RELATIONS.get(name);
                if (columns != null
                        && Boolean.FALSE.equals(
                                SCHEMA_TABLES.get(sqlName(qualified).replaceAll("\\s", "")))) columns = null;
                if (columns != null) {
                    protectedRelation = true;
                    int select = block.projection();
                    if (reads.group().equalsIgnoreCase("table")
                            || columns.metadata().isEmpty()
                            || (select < 0 && implicitSelect)
                            || (select >= 0 && hasWildcardProjection(tokens, select + 1))) return true;
                }
                block.bindings()
                        .put(alias == null ? name : sqlName(alias), columns == null ? CheckColumns.NONE : columns);
                int end = relation.group("comma") == null ? relation.end() : relation.start("comma");
                Arrays.fill(expressions, start, end, ' ');
                if (relation.group("comma") == null) break;
                start = relation.end();
            }
        }
        return protectedRelation && readsBoundFields(new String(expressions), blockAt);
    }

    private static boolean readsBoundFields(String expressions, Map<Integer, QueryBlock> blockAt) {
        var matches = SQL_TOKEN.matcher(expressions).results().toList();
        var tokens = matches.stream().map(token -> sqlName(token.group())).toList();
        for (int index = 0; index < tokens.size(); index++) {
            String token = tokens.get(index);
            var block = blockAt.get(matches.get(index).start());
            if (block == null) continue;
            var columns = block.columnsOf(token);
            boolean protectedAlias = columns != null && !columns.metadata().isEmpty();
            if (follows(tokens, index, ".")) {
                if (columns != null
                        && protectedAlias
                        && index + 2 < tokens.size()
                        && !columns.metadata().contains(tokens.get(index + 2))) {
                    return true;
                }
            } else if ((index == 0
                            || (!tokens.get(index - 1).equals(".")
                                    && !tokens.get(index - 1).equals(":")))
                    && (protectedAlias || block.hasColumn(token))) {
                return true;
            }
        }
        return false;
    }

    private static String sqlName(String spelling) {
        return spelling.strip().replace("\"", "").toLowerCase(Locale.ROOT);
    }

    private static boolean follows(List<String> tokens, int index, String next) {
        return index + 1 < tokens.size() && tokens.get(index + 1).equals(next);
    }

    private static boolean hasWildcardProjection(List<String> tokens, int start) {
        if (tokens.get(start).equals("distinct")) {
            start++;
            if (start + 1 < tokens.size()
                    && tokens.get(start).equals("on")
                    && tokens.get(start + 1).equals("(")) {
                start = afterGroup(tokens, start + 1);
            }
        } else if (tokens.get(start).equals("all")) {
            start++;
        }
        for (int index = start; index < tokens.size(); index++) {
            String token = tokens.get(index);
            if (token.equals("from") || token.equals(")")) return false;
            if (token.equals("*") && (index == start || tokens.get(index - 1).equals(","))) return true;
            if (token.equals("(")) index = afterGroup(tokens, index) - 1;
        }
        return false;
    }

    private static int afterGroup(List<String> tokens, int open) {
        int depth = 1;
        for (int index = open + 1; index < tokens.size(); index++) {
            String token = tokens.get(index);
            if (token.equals("(")) depth++;
            else if (token.equals(")") && --depth == 0) return index + 1;
        }
        return tokens.size();
    }
}
