package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.practices.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.PracticeGuidance;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSandboxStub.Judgement;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewChangeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewDifference;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ScanReportProblemDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemBaselineState;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewedItem;
import de.tum.cit.aet.hephaestus.reviews.spi.SetupReviewRequest;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import tools.jackson.databind.JsonNode;

/**
 * How a setup's review differs from its baseline, the newest earlier closed review of the same setup (ADR 0167 decision
 * 6): its version, its setup, and its evidence, which nothing pins yet.
 */
@Tag("integration")
class SetupReviewChangeIntegrationTest extends ScanEndToEndFixtures {

    private static final String REPOSITORY = "scm.repository";
    private static final BigDecimal BUDGET = new BigDecimal("7.5");

    @Autowired
    private ReviewSummaryQueryService summaries;

    @Autowired
    private PracticeVersionService practiceVersions;

    /** The reviews of one setup, which the first test makes and no test changes. */
    private static @Nullable History history;

    /** A review as it read when it closed. */
    private record Closed(Scan scan, @Nullable ReviewChangeDTO change) {}

    /**
     * Reviews of one setup, each the baseline of the next: two of one commit, one of a later commit, one after an edit of
     * the practice's guidance, and one after an edit of its criteria. The reports of the first two are read before the
     * third one runs.
     */
    private record History(
            Closed first,
            Closed second,
            JsonNode firstSarif,
            JsonNode secondSarif,
            List<ScanReportProblemDTO> secondProblems,
            Closed laterCommit,
            Closed guided,
            Closed stricter) {}

    private History history() throws Exception {
        History made = history;
        if (made != null) return made;
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n"));
        var practice = filePractice(upstream);
        UUID setup = setup(upstream.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, practice);
        sandbox.judgeFiles((slug, path) -> Judgement.notMet("Name what the class is for"));

        var first = closed(upstream, setup);
        var second = closed(upstream, setup);
        // The baseline fields of SARIF, before the harness normalises them.
        var firstSarif = mapper.readTree(rawSarif(first.scan())).path("runs").path(0);
        var secondSarif = mapper.readTree(rawSarif(second.scan())).path("runs").path(0);
        var secondProblems = problems(second.scan());
        push(upstream, Map.of("src/Main.java", "class Main { }\n"));
        var laterCommit = closed(upstream, setup);
        // The reviewer reads why the practice matters, so that edit changes the setup.
        edit(practice, definition -> withGuidance(definition, "A clear file is read faster."));
        var guided = closed(upstream, setup);
        edit(practice, definition -> withCriteria(definition, definition.criteria() + " It names its purpose."));
        var stricter = closed(upstream, setup);

        made = new History(first, second, firstSarif, secondSarif, secondProblems, laterCommit, guided, stricter);
        history = made;
        return made;
    }

    @Test
    void shouldReadSameVersionAndSameSetupWhenAReviewFollowsOneOfTheSameCommit() throws Exception {
        var made = history();
        UUID first = made.first().scan().id();

        assertThat(made.first().change()).isNull();
        assertThat(made.second().change())
                .isEqualTo(new ReviewChangeDTO(first, ReviewDifference.SAME, ReviewDifference.SAME));
        var before = made.firstSarif();
        var after = made.secondSarif();
        assertThat(before.has("baselineGuid")).isFalse();
        assertThat(before.path("results"))
                .singleElement()
                .satisfies(result -> assertThat(result.has("baselineState")).isFalse());
        assertThat(after.path("baselineGuid").asString()).isEqualTo(first.toString());
        assertThat(after.path("results"))
                .singleElement()
                .satisfies(result ->
                        assertThat(result.path("baselineState").asString()).isEqualTo("unchanged"));
        assertThat(made.secondProblems())
                .extracting(problem -> problem.baselineState())
                .containsExactly(ProblemBaselineState.UNCHANGED);
    }

    @Test
    void shouldReadVersionChangedWhenTheReviewPinsALaterCommit() throws Exception {
        var made = history();

        assertThat(made.laterCommit().change())
                .isEqualTo(new ReviewChangeDTO(
                        made.second().scan().id(), ReviewDifference.CHANGED, ReviewDifference.SAME));
    }

    @Test
    void shouldReadSetupChangedWhenAPracticesReviewDigestChanged() throws Exception {
        var made = history();

        assertThat(made.guided().change())
                .isEqualTo(new ReviewChangeDTO(
                        made.laterCommit().scan().id(), ReviewDifference.SAME, ReviewDifference.CHANGED));
        assertThat(made.stricter().change())
                .isEqualTo(new ReviewChangeDTO(
                        made.guided().scan().id(), ReviewDifference.SAME, ReviewDifference.CHANGED));
    }

    private Closed closed(Upstream upstream, UUID setup) {
        var scan = review(request(upstream, setup));
        assertThat(awaitClosed(scan)).as("%s", sandbox.calls).containsEntry("status", "COMPLETE");
        return new Closed(scan, summary(scan, accountId(upstream.admin())).change());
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
                        new ReviewFilterParams(null, null, scan.id(), null, null, null, null, null, null, null),
                        null,
                        reader,
                        PageRequest.of(0, 1))
                .getContent()
                .getFirst();
    }
}
