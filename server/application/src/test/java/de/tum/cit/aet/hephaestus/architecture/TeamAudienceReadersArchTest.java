package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.JavaParameterizedType;
import de.tum.cit.aet.hephaestus.practices.review.TeamAudience;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.repository.Repository;

/**
 * Every read of a table that holds a {@code TEAM} review's content is either guarded by a {@link TeamAudience} fragment
 * in its own query, or listed in {@code team-audience-readers.txt} with a class and a reason (ADR 0167 decision 3).
 *
 * <p>A read is a method of a repository on one of those entities, or any repository method whose SQL names one of
 * those tables, and every call from production code to an inherited read such as {@code findById} on such a
 * repository. Writes ({@code save*}, {@code delete*}, {@code @Modifying}) are not reads. A new unguarded read fails
 * here until its author either adds a fragment or lists it, and a listed read that is now guarded or gone fails too, so
 * the list only shrinks. The classes:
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
    // The only reasons a read may see every row. A read that none of them fits takes a TeamAudience fragment.
    private static final Set<String> ALL_ROWS_REASONS =
            Set.of("NEVER_SERVED", "NEVER_TEAM", "AGGREGATE_NO_TEXT", "OWN_EXPORT_E2");
    private static final Set<String> ENTITIES = Set.of(
            "Result",
            "Problem",
            "ProblemLineage",
            "ReviewItem",
            "Feedback",
            "FeedbackBasis",
            "FeedbackCopy",
            "TeamResult");
    private static final Set<String> TABLES = Set.of(
            "result",
            "problem",
            "problem_lineage",
            "review_item",
            "feedback",
            "feedback_basis",
            "feedback_copy",
            "team_result");
    // A FROM or JOIN and the whole comma list after it: "FROM TeamAdviceSource s, Result r" names Result too.
    private static final Pattern NAMED = Pattern.compile(
            "(?i)\\b(?:from|join)\\s+([\\w.]+(?:\\s+(?:as\\s+)?\\w+)?(?:\\s*,\\s*[\\w.]+(?:\\s+(?:as\\s+)?\\w+)?)*)");
    // The table or entity at the start of each item of that list.
    private static final Pattern SOURCE = Pattern.compile("(?i)(?:^|,)\\s*(?:public\\.)?(\\w+)");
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
    // Normalized as the annotation SQL is: its string literals are blanked, so 'TEAM' reads as ''. That is why
    // TeamAudience.REVIEW is not here: blanked, it would accept a filter on any audience. The others carry the alias
    // team_audience_review, which nothing else uses.
    private static final List<String> FRAGMENTS = Stream.of(
                    TeamAudience.RESULT,
                    TeamAudience.FEEDBACK,
                    TeamAudience.RESULT_READABLE,
                    TeamAudience.FEEDBACK_READABLE,
                    TeamAudience.JPQL_RESULT,
                    TeamAudience.JPQL_FEEDBACK)
            .map(SourceSql::normalized)
            .toList();

    @Test
    void shouldGuardOrListEveryReadOfTeamContent() {
        var reads = new TreeSet<String>();
        for (JavaClass repository : classes) {
            if (!repository.isInterface() || !repository.isAssignableTo(Repository.class)) continue;
            boolean onTeamContent = entity(repository).map(ENTITIES::contains).orElse(false);
            for (JavaMethod method : repository.getMethods()) {
                if (method.isAnnotatedWith(Modifying.class) || WRITES.contains(method.getName())) continue;
                var sql = String.join("\n", SourceSql.annotationSql(method, false));
                // A method without SQL is a derived query of its own entity; a default method only delegates.
                boolean derived = method.getModifiers().contains(JavaModifier.ABSTRACT);
                boolean isRead = sql.isEmpty() ? onTeamContent && derived : namesTeamContent(sql);
                if (isRead && !guarded(sql)) reads.add(key(repository, method.getName()));
            }
        }
        for (JavaClass caller : classes)
            for (JavaMethodCall call : caller.getMethodCallsFromSelf()) {
                var owner = call.getTargetOwner();
                if (!owner.isInterface() || !owner.isAssignableTo(Repository.class)) continue;
                if (!entity(owner).map(ENTITIES::contains).orElse(false)) continue;
                var name = call.getName();
                if (WRITES.contains(name)) continue;
                // A declared method is judged above by its own query; only an inherited read is judged here.
                if (owner.getMethods().stream()
                        .anyMatch(method -> method.getName().equals(name))) continue;
                reads.add(key(owner, name));
            }

        var listed = listed();
        var unlisted = new TreeSet<>(reads);
        unlisted.removeAll(listed.keySet());
        var stale = new TreeSet<>(listed.keySet());
        stale.removeAll(reads);
        assertThat(Map.of("unlisted", unlisted, "stale", stale))
                .as(
                        "Reads of TEAM review content in production code against %s. Add a TeamAudience"
                                + " fragment to an unlisted read, or list it with ONE_REVIEW, CHECKED_IN_JAVA or"
                                + " ALL_ROWS and a reason; remove the line of a read that is now guarded or gone",
                        LIST)
                .isEqualTo(Map.of("unlisted", Set.of(), "stale", Set.of()));
    }

    private static String key(JavaClass repository, String method) {
        return repository.getSimpleName() + "#" + method;
    }

    /** The entity of a Spring Data repository, from its first repository type argument. */
    private static Optional<String> entity(JavaClass repository) {
        for (var type : repository.getInterfaces())
            if (type instanceof JavaParameterizedType parameterized
                    && parameterized.toErasure().isAssignableTo(Repository.class)
                    && !parameterized.getActualTypeArguments().isEmpty())
                return Optional.of(parameterized
                        .getActualTypeArguments()
                        .getFirst()
                        .toErasure()
                        .getSimpleName());
        return Optional.empty();
    }

    private static boolean namesTeamContent(String sql) {
        var named = NAMED.matcher(sql);
        while (named.find()) {
            var source = SOURCE.matcher(named.group(1));
            while (source.find()) {
                var name = source.group(1);
                if (TABLES.contains(name.toLowerCase(Locale.ROOT)) || ENTITIES.contains(name)) return true;
            }
        }
        return false;
    }

    private static boolean guarded(String sql) {
        return FRAGMENTS.stream().anyMatch(sql::contains);
    }

    /** The listed reads, keyed by {@code Repository#method}; each line also names its class and its reason. */
    private static Map<String, String> listed() {
        try {
            var listed = new TreeMap<String, String>();
            for (String line : Files.readAllLines(LIST)) {
                if (line.isBlank() || line.startsWith("#")) continue;
                var parts = line.strip().split("\\s+", 3);
                assertThat(parts)
                        .as("%s: <Repository#method> <class> <reason>", line)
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
