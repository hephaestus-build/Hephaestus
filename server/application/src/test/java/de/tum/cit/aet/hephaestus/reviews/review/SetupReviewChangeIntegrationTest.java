package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeGuidance;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSandboxStub.Judgement;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewChangeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewDifference;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemBaselineState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewedItem;
import de.tum.cit.aet.hephaestus.reviews.spi.SetupReviewRequest;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import tools.jackson.databind.JsonNode;

/**
 * How a setup's review differs from its baseline, the newest earlier closed review of the same setup (ADR 0167 decision
 * 6): its version, its setup, and its evidence, which nothing pins yet. A review that a budget cuts short closes
 * Partial, and a pair it did not review reads Not reviewed, never Absent.
 */
@Tag("integration")
class SetupReviewChangeIntegrationTest extends ScanEndToEndFixtures {

    private static final String REPOSITORY = "scm.repository";
    private static final BigDecimal BUDGET = new BigDecimal("7.5");

    @Autowired
    private ReviewSummaryQueryService summaries;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Test
    void shouldReadSameVersionAndSameSetupWhenAReviewFollowsOneOfTheSameCommit() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n"));
        UUID setup = setup(upstream.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, filePractice(upstream));
        sandbox.judgeFiles((slug, path) -> Judgement.notMet("Name what the class is for"));

        var first = closed(upstream, setup);
        var second = closed(upstream, setup);

        assertThat(summary(first, accountId(upstream.admin())).change()).isNull();
        assertThat(summary(second, accountId(upstream.admin())).change())
                .isEqualTo(new ReviewChangeDTO(first.id(), ReviewDifference.SAME, ReviewDifference.SAME));
        // The baseline fields of SARIF, before the harness normalises them.
        var before = mapper.readTree(rawSarif(first)).path("runs").path(0);
        var after = mapper.readTree(rawSarif(second)).path("runs").path(0);
        assertThat(before.has("baselineGuid")).isFalse();
        assertThat(before.path("results"))
                .singleElement()
                .satisfies(result -> assertThat(result.has("baselineState")).isFalse());
        assertThat(after.path("baselineGuid").asString()).isEqualTo(first.id().toString());
        assertThat(after.path("results"))
                .singleElement()
                .satisfies(result ->
                        assertThat(result.path("baselineState").asString()).isEqualTo("unchanged"));
        assertThat(problems(second))
                .extracting(problem -> problem.baselineState())
                .containsExactly(ProblemBaselineState.UNCHANGED);
    }

    @Test
    void shouldReadVersionChangedWhenTheReviewPinsALaterCommit() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n"));
        UUID setup = setup(upstream.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, filePractice(upstream));
        sandbox.judgeFiles((slug, path) -> Judgement.met());

        var first = closed(upstream, setup);
        push(upstream, Map.of("src/Main.java", "class Main { }\n"));
        var second = closed(upstream, setup);

        assertThat(summary(second, accountId(upstream.admin())).change())
                .isEqualTo(new ReviewChangeDTO(first.id(), ReviewDifference.CHANGED, ReviewDifference.SAME));
    }

    @Test
    void shouldReadSetupChangedWhenAPracticesReviewDigestChanged() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n"));
        var practice = filePractice(upstream);
        UUID setup = setup(upstream.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, practice);
        sandbox.judgeFiles((slug, path) -> Judgement.met());

        var first = closed(upstream, setup);
        // The reviewer reads why the practice matters, so that edit changes the setup.
        edit(practice, definition -> withGuidance(definition, "A clear file is read faster."));
        var guided = closed(upstream, setup);
        edit(practice, definition -> withCriteria(definition, definition.criteria() + " It names its purpose."));
        var stricter = closed(upstream, setup);

        assertThat(summary(guided, accountId(upstream.admin())).change())
                .isEqualTo(new ReviewChangeDTO(first.id(), ReviewDifference.SAME, ReviewDifference.CHANGED));
        assertThat(summary(stricter, accountId(upstream.admin())).change())
                .isEqualTo(new ReviewChangeDTO(guided.id(), ReviewDifference.SAME, ReviewDifference.CHANGED));
    }

    /** A scan does not check that the quoted text is gone, so a model that finds less proves nothing repaired. */
    @Test
    void shouldMatchProblemsAcrossModelsAndReadNoneAsAbsent() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n", "src/Util.java", "class Util {}\n"));
        UUID setup = setup(upstream.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, filePractice(upstream));
        sandbox.judgeFiles((slug, path) -> Judgement.notMet("Name what the file is for"));
        var first = closed(upstream, setup);
        assertThat(jdbc.update("""
                        UPDATE review_practice SET method = method || jsonb_build_object('models', '[]'::jsonb,
                          'modelDigest', review_model_digest('[]'::jsonb)) WHERE review_id = ?
                        """, first.id())).isOne();
        push(
                upstream,
                Map.of("src/Main.java", "class Main {}\n// more\n", "src/Util.java", "class Util {}\n// more\n"));
        sandbox.judgeFiles((slug, path) ->
                path.equals("src/Main.java") ? Judgement.notMet("Name what the file is for") : Judgement.met());

        var second = closed(upstream, setup);

        assertThat(problems(second, false)).singleElement().satisfies(problem -> {
            assertThat(problem.item().path()).isEqualTo("src/Main.java");
            // The problem cites the changed file, so it is the same problem with other content.
            assertThat(problem.baselineState()).isEqualTo(ProblemBaselineState.UPDATED);
        });
        var report = mapper.readTree(
                jdbc.queryForObject("SELECT report::text FROM review WHERE id = ?", String.class, second.id()));
        assertThat(report.path("problemChanges").path("absent").asInt()).isZero();
        assertThat(report.path("practices"))
                .singleElement()
                .satisfies(practice ->
                        assertThat(practice.path("comparison").asString()).isEqualTo("METHOD_CHANGED"));
        assertThat(summary(second, accountId(upstream.admin())).change())
                .isEqualTo(new ReviewChangeDTO(first.id(), ReviewDifference.CHANGED, ReviewDifference.CHANGED));
    }

    @Test
    void shouldClosePartialWithNotReviewedPairsWhenTheBudgetStopsAfterTheFirstFile() throws Exception {
        var cut = budgetCut();

        assertThat(awaitClosed(cut.second())).containsEntry("status", "PARTIAL").containsEntry("stop_reason", "BUDGET");
        var summary = summary(cut.second(), cut.reader());
        assertThat(summary.coverage()).singleElement().satisfies(coverage -> {
            assertThat(coverage.counts().listed()).isEqualTo(2);
            assertThat(coverage.counts().reviewed()).isEqualTo(1);
            assertThat(coverage.counts().notReviewed()).isEqualTo(1);
        });
        assertThat(summary.change())
                .isEqualTo(new ReviewChangeDTO(cut.first().id(), ReviewDifference.CHANGED, ReviewDifference.SAME));
        assertThat(items(cut.second()))
                .map(item -> mapper.<JsonNode>valueToTree(item))
                .anySatisfy(item -> {
                    assertThat(item.path("status").asString()).isEqualTo("NOT_REVIEWED");
                    assertThat(item.path("item").path("path").asString()).isEqualTo(cut.skipped());
                });
    }

    @Test
    void shouldReadAPairThatTheNewerReviewSkippedAsNotReviewedNeverAbsent() throws Exception {
        var cut = budgetCut();
        assertThat(awaitClosed(cut.second())).containsEntry("status", "PARTIAL");

        // The judged file meets the practice now, so its earlier problem is Absent; the skipped file's is not.
        assertThat(problems(cut.second(), false)).singleElement().satisfies(problem -> {
            assertThat(problem.baselineState()).isEqualTo(ProblemBaselineState.ABSENT);
            assertThat(problem.item().path()).isEqualTo(cut.judged());
        });
        assertThat(jdbc.queryForObject(
                        "SELECT (report->'problemChanges'->>'absent')::int FROM review WHERE id = ?",
                        Integer.class,
                        cut.second().id()))
                .isEqualTo(1);
    }

    /** Two files that each miss the practice, then a later commit of both that a one-file budget reviews only once. */
    private record Cut(Scan first, Scan second, String judged, String skipped, long reader) {}

    private Cut budgetCut() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n", "src/Util.java", "class Util {}\n"));
        UUID setup = setup(upstream.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, filePractice(upstream));
        sandbox.judgeFiles((slug, path) -> Judgement.notMet("Name what the file is for"));
        var first = closed(upstream, setup);
        push(upstream, Map.of("src/Main.java", "class Main { }\n", "src/Util.java", "class Util { }\n"));
        // The budget comes from the setup; it is not part of the setup's standard.
        jdbc.update("UPDATE review_setup SET budget_usd = ? WHERE id = ?", oneFileBudget(), setup);
        sandbox.judgeFiles((slug, path) -> Judgement.met());

        var second = review(request(upstream, setup));
        awaitClosed(second);
        assertThat(sandbox.judged).hasSize(1);
        String judged = sandbox.judged.getFirst().path();
        return new Cut(
                first,
                second,
                judged,
                judged.equals("src/Main.java") ? "src/Util.java" : "src/Main.java",
                accountId(upstream.admin()));
    }

    private Scan closed(Upstream upstream, UUID setup) {
        var scan = review(request(upstream, setup));
        assertThat(awaitClosed(scan)).as("%s", sandbox.calls).containsEntry("status", "COMPLETE");
        return scan;
    }

    private Practice filePractice(Upstream upstream) {
        return practice(upstream.workspace(), "clear-files", List.of("src/**"), List.of());
    }

    /** Appends a version of the practice whose definition {@code change} derives from the current one. */
    private void edit(Practice practice, UnaryOperator<PracticeDefinition> change) {
        String current = jdbc.queryForObject(
                "SELECT v.definition::text FROM practice p JOIN practice_version v ON v.id = p.current_version_id"
                        + " WHERE p.id = ?",
                String.class,
                practice.getId());
        practiceVersions.append(
                practice,
                change.apply(mapper.readValue(Objects.requireNonNull(current), PracticeDefinition.class)),
                null);
    }

    private static PracticeDefinition withGuidance(PracticeDefinition d, String whyItMatters) {
        return new PracticeDefinition(
                d.name(),
                d.reviewOn(),
                d.appliesWhen(),
                d.about(),
                d.reads(),
                d.reviewedBy(),
                d.criteria(),
                d.script(),
                d.scan(),
                d.lineNotes(),
                new PracticeGuidance(whyItMatters, null, null, null, null),
                null);
    }

    private static PracticeDefinition withCriteria(PracticeDefinition d, String criteria) {
        return new PracticeDefinition(
                d.name(),
                d.reviewOn(),
                d.appliesWhen(),
                d.about(),
                d.reads(),
                d.reviewedBy(),
                criteria,
                d.script(),
                d.scan(),
                d.lineNotes(),
                d.guidance(),
                null);
    }

    private SetupReviewRequest request(Upstream upstream, UUID setup) {
        return new SetupReviewRequest(
                upstream.workspace().getId(),
                setup,
                new ReviewedItem.RepositoryCommit(upstream.repository().itemId(), null, null),
                UUID.randomUUID(),
                accountId(upstream.admin()));
    }

    private ReviewSummaryDTO summary(Scan scan, long reader) {
        return summaries
                .list(
                        scan.workspaceId(),
                        new ReviewFilterParams(null, null, scan.id(), null, null, null, null, null, null, null, null),
                        null,
                        reader,
                        PageRequest.of(0, 1))
                .getContent()
                .getFirst();
    }
}
