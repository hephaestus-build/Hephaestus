package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.reviews.review.ReviewSandboxStub.Judgement;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewSetupRefDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewedItem;
import de.tum.cit.aet.hephaestus.reviews.spi.SetupReviewRequest;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * The reviews that a setup started form one history, and each compares only with an earlier review of its own setup
 * (ADR 0167 decisions 4 and 6). A scan that no setup started reads as before setups existed.
 */
@Tag("integration")
class SetupReviewHistoryIntegrationTest extends ScanEndToEndFixtures {

    private static final String REPOSITORY = "scm.repository";
    private static final BigDecimal BUDGET = new BigDecimal("7.5");
    /** Admits no file, so a review of a setup with it closes with every file unreviewed. */
    private static final BigDecimal NO_FILE_BUDGET = new BigDecimal("0.0001");
    /** What differs between two reviews of the same commit in a report row: each review's own records. */
    private static final Set<String> PER_REVIEW = Set.of("resultId", "sourceReviewId", "recordedAt");

    /** The history of one repository, which the first test makes and no test changes. */
    private static @Nullable History history;

    @Autowired
    private ReviewSummaryQueryService summaries;

    @Autowired
    private TransactionTemplate transactions;

    /** What the report of a review said when it closed: a later review's results make the earlier ones stale. */
    private record Report(Scan scan, List<JsonNode> items, List<JsonNode> problems, String sarif) {}

    /**
     * The reviews of one commit of a repository with two setups, in the order in which they ran: one of the setup, a
     * scan without a setup, another of the setup, another scan, and one of the other setup. The repository has one file,
     * which meets one practice and not the other. The other setup's review judges nothing, because a review's baseline
     * does not depend on what the review judged.
     */
    private record History(
            Upstream upstream,
            UUID setup,
            UUID otherSetup,
            Report first,
            Report firstScan,
            Scan second,
            Scan secondScan,
            Scan other) {}

    private History history() throws Exception {
        History made = history;
        if (made != null) return made;
        var upstream = upstream(Map.of("src/Util.java", "class Util {}\n"));
        var clear = practice(upstream.workspace(), "clear-files", List.of("src/**"), List.of());
        var small = practice(upstream.workspace(), "small-files", List.of("src/**"), List.of());
        UUID setup = setup(upstream.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, clear, small);
        UUID otherSetup = setup(upstream.workspace(), REPOSITORY, "OPERATIONAL", NO_FILE_BUDGET, clear);
        sandbox.judgeFiles((slug, path) ->
                slug.equals("clear-files") ? Judgement.notMet("Name what the helper is for") : Judgement.met());

        made = new History(
                upstream,
                setup,
                otherSetup,
                report(completed(review(request(upstream, setup)))),
                report(completed(scan(upstream, false, BUDGET, clear, small))),
                completed(review(request(upstream, setup))),
                // Only its baseline is read, so it takes the results that the commit already has.
                completed(scan(upstream, true, BUDGET, clear, small)),
                stoppedByItsBudget(review(request(upstream, otherSetup))));
        history = made;
        return made;
    }

    private Scan completed(Scan scan) {
        assertThat(awaitClosed(scan)).as("%s", sandbox.calls).containsEntry("status", "COMPLETE");
        return scan;
    }

    private Scan stoppedByItsBudget(Scan scan) {
        assertThat(awaitClosed(scan))
                .as("%s", sandbox.calls)
                .containsEntry("status", "PARTIAL")
                .containsEntry("stop_reason", "BUDGET");
        return scan;
    }

    private Report report(Scan scan) {
        return new Report(scan, normalised(items(scan)), normalised(problems(scan)), sarif(scan));
    }

    @Test
    void shouldGiveTheSameReportItemsProblemsAndSarifAsTodaysScanOfTheSameCommit() throws Exception {
        var reviewed = history().first();
        var today = history().firstScan();

        assertThat(baseline(reviewed.scan())).isNull();
        assertThat(baseline(today.scan()))
                .as("today's scan never compares with a setup's review")
                .isNull();
        assertThat(reviewed.items()).isEqualTo(today.items());
        assertThat(today.items())
                .extracting(
                        item -> item.path("practiceSlug").asString(),
                        item -> item.path("outcome").asString(),
                        item -> item.path("problemCount").asInt())
                .containsExactlyInAnyOrder(tuple("clear-files", "NOT_MET", 1), tuple("small-files", "MET", 0));
        assertThat(reviewed.problems()).isEqualTo(today.problems()).hasSize(1);
        assertThat(mapper.readTree(reviewed.sarif()).path("runs").path(0).path("results"))
                .hasSize(1);
        assertThat(reviewed.sarif()).isEqualTo(today.sarif());
    }

    @Test
    void shouldListOnlyTheReviewsOfOneSetupNewestFirst() throws Exception {
        var made = history();

        // A newer review of the other setup, and an older and a newer scan, are of the same repository.
        var listed = list(made, made.setup());
        assertThat(listed)
                .extracting(ReviewSummaryDTO::id, ReviewSummaryDTO::itemVersion)
                .containsExactly(
                        tuple(made.second().id(), made.upstream().commit()),
                        tuple(made.first().scan().id(), made.upstream().commit()));
        assertThat(listed)
                .extracting(ReviewSummaryDTO::setup)
                .containsOnly(new ReviewSetupRefDTO(made.setup(), "Repository check"));
        assertThat(list(made, made.otherSetup()))
                .as("the older reviews are of the first setup")
                .extracting(ReviewSummaryDTO::id)
                .containsExactly(made.other().id());
    }

    private List<ReviewSummaryDTO> list(History made, UUID setup) {
        return summaries
                .list(
                        made.upstream().workspace().getId(),
                        new ReviewFilterParams(null, null, null, null, null, null, null, null, null, null),
                        setup,
                        accountId(made.upstream().admin()),
                        PageRequest.of(0, 20))
                .getContent();
    }

    @Test
    void shouldCompareASetupReviewOnlyWithAnEarlierReviewOfItsSetup() throws Exception {
        var made = history();

        assertThat(baseline(made.other()))
                .as("earlier scans, and earlier reviews of another setup")
                .isNull();
        assertThat(baseline(made.second()))
                .as("the newer scan is not its baseline")
                .isEqualTo(made.first().scan().id());
    }

    @Test
    void shouldCompareTodaysScanOnlyWithAnEarlierScanWithoutASetup() throws Exception {
        var made = history();

        assertThat(baseline(made.secondScan()))
                .as("the newer setup review is not its baseline")
                .isEqualTo(made.firstScan().scan().id());
    }

    @Test
    void shouldKeepTheSetupsNameWhenTheSetupIsRemoved() throws Exception {
        var made = history();

        assertThat(summaryAfter(made, "UPDATE review_setup SET removed_at = now(), enabled = false WHERE id = ?")
                        .setup())
                .isEqualTo(new ReviewSetupRefDTO(made.otherSetup(), "Repository check"));
    }

    @Test
    void shouldReadNoSetupWhenTheSetupIsDeleted() throws Exception {
        assertThat(summaryAfter(
                                history(),
                                "DELETE FROM review_setup_practice WHERE setup_id = ?",
                                "DELETE FROM review_setup WHERE id = ?")
                        .setup())
                .isNull();
    }

    /** The other setup's review as the history reads it after {@code changes} of that setup, which are rolled back. */
    private ReviewSummaryDTO summaryAfter(History made, String... changes) {
        return Objects.requireNonNull(transactions.execute(status -> {
            status.setRollbackOnly();
            for (String change : changes)
                assertThat(jdbc.update(change, made.otherSetup())).isOne();
            return summary(made.other(), accountId(made.upstream().admin()));
        }));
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

    private SetupReviewRequest request(Upstream upstream, UUID setup) {
        return new SetupReviewRequest(
                upstream.workspace().getId(),
                setup,
                new ReviewedItem.RepositoryCommit(upstream.repository().itemId(), null, null),
                UUID.randomUUID(),
                accountId(upstream.admin()));
    }

    /** Report rows as JSON, with each review's own record ids and times replaced. */
    private List<JsonNode> normalised(List<?> rows) {
        return rows.stream().map(row -> replace(mapper.valueToTree(row))).toList();
    }

    private static JsonNode replace(JsonNode node) {
        if (node instanceof ObjectNode object) {
            // A problem's own id; an item's id names the same file in both reviews and stays.
            if (object.has("resultId") && object.has("id")) object.put("id", "id");
            for (String name : List.copyOf(object.propertyNames()))
                if (PER_REVIEW.contains(name)) object.put(name, name);
                else replace(object.path(name));
        } else for (JsonNode child : node) replace(child);
        return node;
    }
}
