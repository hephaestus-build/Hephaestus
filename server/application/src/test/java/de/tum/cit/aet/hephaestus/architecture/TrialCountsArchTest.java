package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.Repository;

/**
 * A practice trial is a review with kind {@code TRIAL}, and production metrics exclude it (ADR 0118 decision 9). So
 * a count, sum or average that reads {@code review} compares the kind or origin in the same query, or stands in {@link #DECIDED}
 * with the reason why it needs no comparison.
 *
 * <p>This reads the text of a query and the name of a derived {@code count} method. It does not see an inherited
 * {@code count()}, a page total, a criteria query, the size of a loaded list, or an aggregate around a {@code UNION}.
 */
class TrialCountsArchTest extends HephaestusArchitectureTest {
    private static final Set<String> DECIDED = Set.of(
            // The filter that every selection starts with, in the same class, admits only the reader's own trials.
            "ReviewQueriesImpl#count",
            // Numbers the reviews that recorded a result about a developer, and a trial records none.
            "ResultQueriesImpl#placesOnWork",
            // The board reviews that one member asked for on one captured version, and a trial is never one.
            "ReviewRepository#countRetriableOfBoard",
            // The upgrade counts the jobs that it moves to the history, and the jobs of a trial move too.
            "StoppedReviewHistory#inspectSource",
            // The progress of exactly the reviews that the caller read and may see. A trial shows its own progress too.
            "ReviewItemRepository#progress",
            // The counts of exactly the reviews on the page that the caller read and may see, as for the progress.
            "ReviewItemRepository#practiceCounts",
            // Asks whether a test of one saved case judged a person, and only a trial names a saved case.
            "ReviewRunRepository#tested");

    private static final Pattern AGGREGATE =
            Pattern.compile("(?i)\\b(?:count|sum|avg|percentile_cont|percentile_disc)\\s*\\(");
    // SourceSql blanks the literals, so this sees that a kind or origin is compared, not with what.
    private static final Pattern SCOPE =
            Pattern.compile("(?i)\\b(?:(\\w+)\\s*\\.\\s*)?(?:kind|origin)\\s*(?:=|<>|!=|(?:not\\s+)?in\\b|is\\b)");

    // The review that a BoardAudience fragment looks up decides who may read a row, never which reviews a figure holds.
    private static final Pattern AUDIENCE_REVIEW = Pattern.compile("(?i)\\breview\\s+(?:board|staff)_review\\b");

    @Test
    void shouldDecideOnTrialsInEveryFigureAboutReviews() {
        assertThat(undecided(classes))
                .as("Figures about reviews that do not compare the kind or origin. Use REVIEWED_WORK or"
                        + " KindNot in a derived query, or add the query to DECIDED with a reason")
                .containsExactlyInAnyOrderElementsOf(DECIDED);
    }

    @Test
    void shouldSeeEveryFormOfAFigure() {
        var fixtures =
                new ClassFileImporter().importClasses(TrialCountFixtures.Reviews.class, TrialCountFixtures.Store.class);

        assertThat(undecided(fixtures))
                .containsExactlyInAnyOrder(
                        "TrialCountFixtures$Reviews#mean",
                        "TrialCountFixtures$Reviews#byItemKind",
                        "TrialCountFixtures$Reviews#besideADecidedOne",
                        "TrialCountFixtures$Reviews#countByWorkspaceId",
                        "TrialCountFixtures$Store#total");
    }

    private static Set<String> undecided(JavaClasses classes) {
        var undecided = new TreeSet<String>();
        for (JavaClass type : classes) {
            String owner = type.getName().substring(type.getPackageName().length() + 1);
            for (JavaMethod method : type.getMethods()) {
                var sql = SourceSql.annotationSql(method, false);
                if (sql.isEmpty() ? isUndecidedDerivedCount(type, method) : hasUndecidedFigure(sql))
                    undecided.add(owner + "#" + method.getName());
            }
            BoardAudienceReadersArchTest.loadedQueries(type).forEach((method, queries) -> {
                if (hasUndecidedFigure(queries)) undecided.add(owner + "#" + method);
            });
        }
        return undecided;
    }

    private static boolean hasUndecidedFigure(Collection<String> queries) {
        return queries.stream()
                .map(sql -> AUDIENCE_REVIEW.matcher(sql).replaceAll("audience_guard"))
                .flatMap(BoardAudienceReadersArchTest.SET_OPERATOR::splitAsStream)
                .anyMatch(piece ->
                        BoardAudienceReadersArchTest.named(piece).stream().anyMatch("review"::equalsIgnoreCase)
                                && AGGREGATE.matcher(piece).find()
                                && !comparesReviewScope(piece));
    }

    private static boolean comparesReviewScope(String sql) {
        var scope = SCOPE.matcher(sql);
        while (scope.find()) {
            var alias = scope.group(1);
            // An item kind beside a review says nothing about whether the review was a trial.
            if (alias == null
                    || alias.equalsIgnoreCase("review")
                    || Pattern.compile("(?i)\\breview\\s+(?:as\\s+)?" + Pattern.quote(alias) + "\\b")
                            .matcher(sql)
                            .find()) return true;
        }
        return false;
    }

    private static boolean isUndecidedDerivedCount(JavaClass type, JavaMethod method) {
        return type.isAssignableTo(Repository.class)
                && BoardAudienceReadersArchTest.entity(type)
                        .filter("Review"::equals)
                        .isPresent()
                && method.getModifiers().contains(JavaModifier.ABSTRACT)
                && method.getName().startsWith("count")
                && !method.getName().contains("Origin")
                && !method.getName().contains("Kind");
    }
}
