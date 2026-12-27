package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaParameterizedType;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import de.tum.cit.aet.hephaestus.mentor.conversation.TeamQuestionWithdrawals;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackAudience;
import de.tum.cit.aet.hephaestus.reviews.review.TeamAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.ContentAudienceGuard;
import jakarta.persistence.criteria.CriteriaQuery;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.asm.ClassReader;
import org.springframework.asm.ClassVisitor;
import org.springframework.asm.Handle;
import org.springframework.asm.MethodVisitor;
import org.springframework.asm.Opcodes;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.Repository;

/**
 * Every read of a table that holds a {@code TEAM} review's content is either guarded by a {@link TeamAudience} or
 * {@link FeedbackAudience} fragment in its own query, or listed in {@code team-audience-readers.txt} with a class and a reason (ADR 0167 decision 3).
 *
 * <p>A read is any of these:
 *
 * <ul>
 *   <li>a method of a repository on one of those entities, or any repository method whose query annotation names one
 *       of those tables, also when a query interface that the repository extends declares it;
 *   <li>a query that the bytecode of any production method loads, for instance through {@code JdbcClient} or the
 *       {@code EntityManager}; a fragment implementation's queries count as its repository's;
 *   <li>a Criteria query with one of those entities as a root, which has no text, so no fragment guards it;
 *   <li>a call from production code to an inherited read such as {@code findById}, on any interface that extends such
 *       a repository.
 * </ul>
 *
 * <p>Writes ({@code save*}, {@code delete*}, {@code @Modifying}, and queries that start with {@code INSERT},
 * {@code UPDATE} or {@code DELETE}) are not reads. A query is guarded when it applies a result fragment where its
 * {@code result} table has the alias {@code r}, or a feedback fragment where its {@code feedback} table has the alias
 * {@code f}, the aliases that the fragments name; a query with {@code UNION}, {@code INTERSECT} or {@code EXCEPT} is
 * guarded only when each piece that names those tables is. A new unguarded read fails here until its author either adds
 * a fragment or lists it, and a listed read that is now guarded or gone fails too, so the list only shrinks. The
 * classes:
 *
 * <ul>
 *   <li>{@code ONE_REVIEW}: reads the rows of one review that the caller has already let the reader read, or of the
 *       review being written;
 *   <li>{@code CHECKED_IN_JAVA}: the caller checks the audience in code ({@code TeamAudience.shown}, {@code
 *       TeamReaders.readable}, {@code ContentAudienceGuard});
 *   <li>{@code ALL_ROWS}: sees every row whatever the audience, for one reason that its first word names: {@code
 *       NEVER_SERVED} (a job, erasure, a lock or a writer, so no row reaches a reader), {@code NEVER_TEAM} (a
 *       {@code TEAM} review never holds these rows), {@code AGGREGATE_NO_TEXT} (no text and no outcome per review) or
 *       {@code OWN_EXPORT_E2} (the person's own export, decision E2).
 * </ul>
 */
class TeamAudienceReadersArchTest extends HephaestusArchitectureTest {
    private static final Path LIST = Path.of("src/test/resources/architecture/team-audience-readers.txt");
    private static final Set<String> CLASSES = Set.of("ONE_REVIEW", "CHECKED_IN_JAVA", "ALL_ROWS");
    // The only reasons a read may see every row. A read that none of them fits takes a TeamAudience or FeedbackAudience
    // fragment.
    private static final Set<String> ALL_ROWS_REASONS =
            Set.of("NEVER_SERVED", "NEVER_TEAM", "AGGREGATE_NO_TEXT", "OWN_EXPORT_E2");
    private static final Set<String> ENTITIES = Set.of(
            "Result",
            "Problem",
            "ProblemLineage",
            "ReviewItem",
            "Feedback",
            "TextSource",
            "FeedbackCopy",
            "TeamResult");
    private static final Set<String> TABLES = Set.of(
            "result",
            "problem",
            "problem_lineage",
            "review_item",
            "feedback",
            "text_source",
            "feedback_copy",
            "team_result");
    private static final Pattern FROM = Pattern.compile("(?i)\\bfrom\\b");
    private static final Pattern JOINED = Pattern.compile("(?i)\\bjoin\\s+(?:lateral\\s+)?(?:public\\.)?(\\w+)");
    // A keyword that ends a FROM list when it stands outside parentheses.
    private static final Pattern CLAUSE = Pattern.compile("(?i)(?:where|join|left|right|inner|full|cross|natural|on"
            + "|group|order|limit|offset|having|union|intersect|except|window|for|returning|fetch)\\b");
    static final Pattern SET_OPERATOR = Pattern.compile("(?i)\\b(?:union|intersect|except)\\b");
    // A query, or the FROM or JOIN part of one that the code assembles at run time around a variable.
    private static final Pattern QUERY =
            Pattern.compile("(?i)^\\(?\\s*(?:select|with|from|join|left\\s+join|inner\\s+join)\\b");
    private static final Pattern RESULT_ALIAS = Pattern.compile("(?i)\\bresult\\s+(?:as\\s+)?r\\b");
    private static final Pattern FEEDBACK_ALIAS = Pattern.compile("(?i)\\bfeedback\\s+(?:as\\s+)?f\\b");
    private static final Set<String> WRITES = Set.of(
            "save",
            "saveAll",
            "saveAndFlush",
            "saveAllAndFlush",
            "delete",
            "deleteAll",
            "deleteById",
            "deleteAllById",
            "deleteAllInBatch",
            "deleteAllByIdInBatch",
            "flush");
    // The fragments of FeedbackAudience name the audiences that a reader may see. A blanked literal would accept any
    // other, so each query gets these names for them before its literals are blanked.
    private static final String OPEN_FEEDBACK = "feedback_audience_open";
    private static final String READABLE_FEEDBACK = "feedback_audience_readable";
    // Normalized as the annotation SQL is: its string literals are blanked, so 'TEAM' reads as ''. That is why
    // TeamAudience.REVIEW_Q and its siblings are not here: blanked, they would accept a filter on any audience. The
    // others carry the alias team_audience_review, which nothing else uses, and name the alias of the row they guard:
    // r or f.
    private static final List<String> RESULT_FRAGMENTS = normalized(
            TeamAudience.RESULT, TeamAudience.RESULT_READABLE, TeamAudience.STAFF_RESULT, TeamAudience.JPQL_RESULT);
    private static final List<String> FEEDBACK_FRAGMENTS = Stream.concat(
                    normalized(TeamAudience.FEEDBACK, TeamAudience.FEEDBACK_READABLE, TeamAudience.JPQL_FEEDBACK)
                            .stream(),
                    Stream.of(OPEN_FEEDBACK, READABLE_FEEDBACK))
            .toList();

    @Test
    void shouldGuardOrListEveryReadOfTeamContent() {
        var reads = reads(classes);
        var listed = listed();
        var unlisted = new TreeSet<>(reads);
        unlisted.removeAll(listed.keySet());
        var stale = new TreeSet<>(listed.keySet());
        stale.removeAll(reads);
        assertThat(Map.of("unlisted", unlisted, "stale", stale))
                .as(
                        "Reads of TEAM review content in production code against %s. Add a TeamAudience"
                                + " or FeedbackAudience fragment to an unlisted read, or list it with ONE_REVIEW, CHECKED_IN_JAVA or"
                                + " ALL_ROWS and a reason; remove the line of a read that is now guarded or gone",
                        LIST)
                .isEqualTo(Map.of("unlisted", Set.of(), "stale", Set.of()));
    }

    /**
     * The audience of a person's own words answers without the team mentoring setting, so it reads no content: only the
     * withdrawal of the person's own question asks it, and the guard itself, which adds the setting for every read.
     */
    @Test
    void shouldAskTheAudienceOfOwnWordsOnlyToTakeAQuestionBack() {
        var callers = new TreeSet<String>();
        for (JavaClass caller : classes)
            for (JavaMethodCall call : caller.getMethodCallsFromSelf())
                if (call.getName().equals("inAudienceForOwnWords")
                        && call.getTargetOwner().isAssignableTo(ContentAudienceGuard.class))
                    callers.add(caller.getName());

        assertThat(callers)
                .containsExactlyInAnyOrder(
                        // The adapter is package-private to its module.
                        "de.tum.cit.aet.hephaestus.reviews.adapter.ContentAudienceGuardAdapter",
                        TeamQuestionWithdrawals.class.getName());
    }

    @Test
    void shouldSeeEveryFormOfARead() {
        var fixtures = new ClassFileImporter()
                .importClasses(
                        TeamAudienceReaderFixtures.Results.class,
                        TeamAudienceReaderFixtures.Pieces.class,
                        TeamAudienceReaderFixtures.Lookup.class,
                        TeamAudienceReaderFixtures.Joined.class,
                        TeamAudienceReaderFixtures.JoinedImpl.class,
                        TeamAudienceReaderFixtures.Store.class,
                        TeamAudienceReaderFixtures.Caller.class);

        assertThat(reads(fixtures))
                .containsExactlyInAnyOrder(
                        "Results#afterLateral",
                        "Results#besideAUnion",
                        "Results#onAnotherAlias",
                        "Results#joined",
                        "Pieces#ofATeam",
                        "TeamAudienceReaderFixtures$Store#count",
                        "TeamAudienceReaderFixtures$Store#criteria",
                        "Lookup#findById");
    }

    /** The reads of team content among {@code classes} that no fragment guards, keyed by owner and method name. */
    static Set<String> reads(JavaClasses classes) {
        var reads = new TreeSet<String>();
        // A query interface that a repository extends, and which repository's reads it holds.
        Map<String, String> fragmentOf = new HashMap<>();
        // Only the repository that extends a query interface itself holds it, not one that inherits it.
        for (JavaClass repository : classes)
            if (isRepository(repository))
                for (JavaClass direct : repository.getRawInterfaces())
                    if (!direct.isAssignableTo(Repository.class) && !isFramework(direct))
                        Stream.concat(Stream.of(direct), direct.getAllRawInterfaces().stream())
                                .forEach(type -> fragmentOf.putIfAbsent(type.getName(), repository.getSimpleName()));
        Set<String> implemented = new HashSet<>();
        for (JavaClass type : classes)
            if (!type.isInterface())
                for (JavaClass contract : type.getAllRawInterfaces())
                    if (fragmentOf.containsKey(contract.getName())) implemented.add(contract.getName());

        for (JavaClass repository : classes) {
            if (!isRepository(repository)) continue;
            boolean onTeamContent = entity(repository).map(ENTITIES::contains).orElse(false);
            for (JavaMethod method : repository.getAllMethods()) {
                var owner = method.getOwner();
                // Another repository's own method is judged there; the framework's are judged at their calls.
                if (isFramework(owner) || (!owner.equals(repository) && owner.isAssignableTo(Repository.class)))
                    continue;
                if (method.isAnnotatedWith(Modifying.class) || WRITES.contains(method.getName())) continue;
                var sql = String.join("\n", sqlOf(SourceSql.annotationQueries(method, false)));
                // A method without SQL is a derived query of its own entity, unless a fragment implementation answers
                // it; a default method only delegates.
                boolean derived =
                        method.getModifiers().contains(JavaModifier.ABSTRACT) && !implemented.contains(owner.getName());
                boolean isRead = sql.isEmpty() ? onTeamContent && derived : namesTeamContent(sql);
                // A derived query has no SQL, so nothing guards it.
                if (isRead && (sql.isEmpty() || !guarded(sql)))
                    reads.add(repository.getSimpleName() + "#" + method.getName());
            }
        }
        for (JavaClass type : classes) {
            String owner = type.getName().substring(type.getPackageName().length() + 1);
            for (JavaClass contract : type.getAllRawInterfaces()) {
                var repository = fragmentOf.get(contract.getName());
                if (repository != null) {
                    owner = repository;
                    break;
                }
            }
            String key = owner;
            loadedQueries(type).forEach((method, queries) -> {
                if (queries.stream().anyMatch(sql -> namesTeamContent(sql) && !guarded(sql)))
                    reads.add(key + "#" + method);
            });
            for (JavaMethod method : type.getMethods())
                if (isCriteriaRead(method)) reads.add(key + "#" + method.getName());
        }
        for (JavaClass caller : classes)
            for (JavaMethodCall call : caller.getMethodCallsFromSelf()) {
                var owner = call.getTargetOwner();
                if (!isRepository(owner)) continue;
                if (!entity(owner).map(ENTITIES::contains).orElse(false)) continue;
                var name = call.getName();
                if (WRITES.contains(name)) continue;
                // A method that the application declares is judged above by its own query; only the framework's
                // inherited reads are judged here.
                if (owner.getAllMethods().stream()
                        .anyMatch(method -> method.getName().equals(name) && !isFramework(method.getOwner()))) continue;
                reads.add(owner.getSimpleName() + "#" + name);
            }
        return reads;
    }

    /** A subquery is not a read of its own: the query that holds it is judged by its root. */
    private static boolean isCriteriaRead(JavaMethod method) {
        return method.getMethodCallsFromSelf().stream()
                        .anyMatch(call -> call.getName().equals("from")
                                && call.getTargetOwner().isAssignableTo(CriteriaQuery.class))
                && method.getReferencedClassObjects().stream()
                        .anyMatch(root -> ENTITIES.contains(root.getRawType().getSimpleName()));
    }

    private static boolean isRepository(JavaClass type) {
        return type.isInterface() && type.isAssignableTo(Repository.class);
    }

    private static boolean isFramework(JavaClass type) {
        return type.getPackageName().startsWith("org.springframework")
                || type.getPackageName().startsWith("java.");
    }

    /** The entity of a Spring Data repository, from the first repository type argument along its interfaces. */
    static Optional<String> entity(JavaClass repository) {
        for (var type : repository.getInterfaces()) {
            if (type instanceof JavaParameterizedType parameterized
                    && parameterized.toErasure().isAssignableTo(Repository.class)
                    && !parameterized.getActualTypeArguments().isEmpty())
                return Optional.of(parameterized
                        .getActualTypeArguments()
                        .getFirst()
                        .toErasure()
                        .getSimpleName());
            var inherited = entity(type.toErasure());
            if (inherited.isPresent()) return inherited;
        }
        return Optional.empty();
    }

    /**
     * The queries that each method of {@code type} loads, normalized: every string constant, and the constant parts of
     * every string concatenation, that starts as a query. A text block and folded constants arrive whole. A lambda's
     * queries count as the method that holds it.
     */
    static Map<String, List<String>> loadedQueries(JavaClass type) {
        Map<String, List<String>> queries = new HashMap<>();
        String resource = type.getName().replace('.', '/') + ".class";
        try (InputStream in = TeamAudienceReadersArchTest.class.getClassLoader().getResourceAsStream(resource)) {
            if (in == null) return queries;
            new ClassReader(in)
                    .accept(
                            new ClassVisitor(Opcodes.ASM9) {
                                @Override
                                public MethodVisitor visitMethod(
                                        int access,
                                        String name,
                                        String descriptor,
                                        @Nullable String signature,
                                        String @Nullable [] exceptions) {
                                    String method = holder(name);
                                    return new MethodVisitor(Opcodes.ASM9) {
                                        @Override
                                        public void visitLdcInsn(Object value) {
                                            if (value instanceof String text) add(method, text);
                                        }

                                        @Override
                                        public void visitInvokeDynamicInsn(
                                                String indyName,
                                                String indyDescriptor,
                                                Handle bootstrap,
                                                Object... arguments) {
                                            if (indyName.equals("makeConcatWithConstants")
                                                    && arguments.length > 0
                                                    && arguments[0] instanceof String recipe)
                                                add(method, recipe(recipe, arguments));
                                        }
                                    };
                                }

                                private void add(String method, String text) {
                                    var sql = sqlOf(text);
                                    if (QUERY.matcher(sql).find())
                                        queries.computeIfAbsent(method, any -> new ArrayList<>())
                                                .add(sql);
                                }
                            },
                            ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return queries;
    }

    /** The method that a synthetic lambda body {@code lambda$name$n} belongs to, else the method itself. */
    private static String holder(String method) {
        if (!method.startsWith("lambda$")) return method;
        int end = method.indexOf('$', "lambda$".length());
        return end < 0 ? method : method.substring("lambda$".length(), end);
    }

    /** A concatenation recipe with each argument blanked and each constant placed. */
    private static String recipe(String recipe, Object[] arguments) {
        var text = new StringBuilder();
        int constant = 1;
        for (int index = 0; index < recipe.length(); index++) {
            char character = recipe.charAt(index);
            if (character == '\u0001') text.append(' ');
            else if (character == '\u0002')
                text.append(constant < arguments.length ? String.valueOf(arguments[constant++]) : " ");
            else text.append(character);
        }
        return text.toString();
    }

    private static boolean namesTeamContent(String sql) {
        return named(sql).stream()
                .anyMatch(name -> TABLES.contains(name.toLowerCase(Locale.ROOT)) || ENTITIES.contains(name));
    }

    /** The tables and entities that the query names: each item of a FROM list, and each JOIN target. */
    static Set<String> named(String sql) {
        var names = new LinkedHashSet<String>();
        var joined = JOINED.matcher(sql);
        while (joined.find()) names.add(joined.group(1));
        var from = FROM.matcher(sql);
        while (from.find()) names.addAll(fromList(sql, from.end()));
        return names;
    }

    /**
     * The first word of each item of the FROM list that starts at {@code start}: items are split by commas outside
     * parentheses, and the list ends at a clause keyword or a closing parenthesis outside them. A LATERAL item or a
     * subquery names nothing itself; the FROM inside a subquery is read on its own.
     */
    private static List<String> fromList(String sql, int start) {
        var names = new ArrayList<String>();
        var item = new StringBuilder();
        int depth = 0;
        for (int index = start; index <= sql.length(); index++) {
            boolean end = index == sql.length();
            char character = end ? ',' : sql.charAt(index);
            if (!end
                    && depth == 0
                    && startsWord(sql, index)
                    && CLAUSE.matcher(sql).region(index, sql.length()).lookingAt()) end = true;
            if (character == '(') depth++;
            else if (character == ')' && depth-- == 0) end = true;
            if (end || (depth == 0 && character == ',')) {
                var words = item.toString().strip().replaceFirst("(?i)^public\\.", "");
                int space = words.indexOf(' ');
                String first = space < 0 ? words : words.substring(0, space);
                if (!first.isEmpty() && !first.startsWith("(") && !first.equalsIgnoreCase("lateral")) names.add(first);
                item.setLength(0);
                if (end) break;
            } else item.append(character);
        }
        return names;
    }

    private static boolean startsWord(String sql, int index) {
        return index == 0 || !(Character.isLetterOrDigit(sql.charAt(index - 1)) || sql.charAt(index - 1) == '_');
    }

    private static boolean guarded(String sql) {
        for (String piece : SET_OPERATOR.split(sql, -1))
            if (namesTeamContent(piece) && !guardedPiece(piece)) return false;
        return true;
    }

    /** A piece applies a result fragment beside {@code result r}, or a feedback fragment beside {@code feedback f}. */
    private static boolean guardedPiece(String piece) {
        for (String fragment : RESULT_FRAGMENTS)
            if (piece.contains(fragment)
                    && RESULT_ALIAS.matcher(piece.replace(fragment, " ")).find()) return true;
        for (String fragment : FEEDBACK_FRAGMENTS)
            if (piece.contains(fragment)
                    && FEEDBACK_ALIAS.matcher(piece.replace(fragment, " ")).find()) return true;
        return false;
    }

    private static List<String> sqlOf(List<String> queries) {
        return queries.stream().map(TeamAudienceReadersArchTest::sqlOf).toList();
    }

    private static String sqlOf(String query) {
        return SourceSql.normalized(query.replace(FeedbackAudience.SHOWN, OPEN_FEEDBACK)
                .replace(FeedbackAudience.READABLE, READABLE_FEEDBACK));
    }

    private static List<String> normalized(String... fragments) {
        return Stream.of(fragments).map(SourceSql::normalized).toList();
    }

    /** The listed reads, keyed by {@code Owner#method}; each line also names its class and its reason. */
    private static Map<String, String> listed() {
        try {
            var listed = new TreeMap<String, String>();
            for (String line : Files.readAllLines(LIST)) {
                if (line.isBlank() || line.startsWith("#")) continue;
                var parts = line.strip().split("\\s+", 3);
                assertThat(parts)
                        .as("%s: <Owner#method> <class> <reason>", line)
                        .hasSize(3);
                assertThat(CLASSES).as(line).contains(parts[1]);
                if (parts[1].equals("ALL_ROWS")) {
                    var reason = parts[2].split("\\s+", 2);
                    var rule = "%s: an ALL_ROWS reason starts with one of %s, then says why";
                    assertThat(reason).as(rule, line, ALL_ROWS_REASONS).hasSize(2);
                    assertThat(ALL_ROWS_REASONS)
                            .as(rule, line, ALL_ROWS_REASONS)
                            .contains(reason[0]);
                }
                listed.put(parts[0], parts[1]);
            }
            return listed;
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
