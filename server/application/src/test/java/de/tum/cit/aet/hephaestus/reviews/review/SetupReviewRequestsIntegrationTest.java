package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeLevel;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSandboxStub.Judged;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSandboxStub.Judgement;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCoverageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewItemCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.scan.dto.ScanReportProblemDTO;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewedItem;
import de.tum.cit.aet.hephaestus.reviews.spi.SetupReviewRequest;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

/**
 * A review setup starts a review of a repository at a commit: the setup gives the practices, the budget and the
 * audience, and the review runs and closes as a scan does. The refusals run no scan; each one records no review.
 */
@Tag("integration")
class SetupReviewRequestsIntegrationTest extends ScanEndToEndFixtures {

    private static final String REPOSITORY = "scm.repository";
    private static final BigDecimal BUDGET = new BigDecimal("7.5");

    /** The reviews of one repository, which the first test makes and no test changes. */
    private static @Nullable History history;

    /** The repository of the refusals. */
    private static @Nullable Refusing refusing;

    @Autowired
    private ReviewSummaryQueryService summaries;

    @Autowired
    private ReviewRepository reviewRows;

    /** A review as it read when it closed. */
    private record Closed(
            Scan scan, List<Judged> judged, List<ScanReportProblemDTO> problems, List<ReviewCoverageDTO> coverage) {}

    /**
     * The reviews of one commit in the order in which they ran: two of the setup of a practice of the files and one of
     * the repository, and one that no setup starts, with a practice of the repository that its capture cannot settle and
     * one that cites a rule that it did not read.
     *
     * @param repeated what a repeat of the first request returned while its review ran
     * @param unselected a practice of the files that no setup selects
     * @param open the practice of the repository that its capture cannot settle
     * @param unread the practice of the repository that cites a rule that it did not read
     */
    private record History(
            Upstream upstream,
            Practice files,
            Practice unselected,
            Practice merge,
            Practice open,
            Practice unread,
            UUID setup,
            UUID key,
            Closed first,
            Scan repeated,
            Closed again,
            Closed all) {}

    private History history() throws Exception {
        History made = history;
        if (made != null) return made;
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n", "src/Util.java", "class Util {}\n"));
        var files = filePractice(upstream, "clear-files");
        var unselected = filePractice(upstream, "not-selected");
        var merge = repositoryPractice(upstream.workspace(), "merge-rule");
        UUID setup = setup(upstream.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, files, merge);
        UUID key = UUID.randomUUID();

        judgeTheHelperNotMet();
        var requested = review(request(upstream, setup, key, null));
        var repeated = review(request(upstream, setup, key, null));
        var first = closed(requested, "COMPLETE");
        judgeTheHelperNotMet();
        var again = closed(review(request(upstream, setup, UUID.randomUUID(), null)), "COMPLETE");

        var open = repositoryPractice(upstream.workspace(), "open-rule");
        var unread = repositoryPractice(upstream.workspace(), "unread-rule");
        judgeTheHelperNotMet();
        sandbox.judgeRepository(slug -> switch (slug) {
            case "open-rule" -> Judgement.couldNotDetermine("Which checks must pass before a merge?");
            case "unread-rule" ->
                Judgement.notMetCiting("A change merges without its checks", "scm.repository.merge-rule");
            default -> Judgement.met();
        });
        var all = closed(scan(upstream, false), "PARTIAL");

        made = new History(upstream, files, unselected, merge, open, unread, setup, key, first, repeated, again, all);
        history = made;
        return made;
    }

    private void judgeTheHelperNotMet() {
        sandbox.judgeFiles((slug, path) ->
                path.equals("src/Util.java") ? Judgement.notMet("Name what the helper is for") : Judgement.met());
    }

    private Closed closed(Scan scan, String status) {
        assertThat(awaitClosed(scan)).as("%s", sandbox.calls).containsEntry("status", status);
        return new Closed(scan, List.copyOf(sandbox.judged), problems(scan), coverage(scan));
    }

    @Test
    void shouldRecordTheSetupOnOneReviewForEachKeyWhenItClosesWithItsReport() throws Exception {
        var made = history();
        var upstream = made.upstream();
        var scan = made.first().scan();

        assertThat(made.repeated()).as("a repeated key").isEqualTo(scan);
        assertRefused(
                () -> review(request(upstream, made.setup(), made.key(), upstream.commit())),
                ReviewRequestRejected.Reason.REQUEST_CONFLICT);
        assertThat(jdbc.queryForMap(
                        "SELECT kind, setup_id, audience, version_kind, origin, requested_by_id, batch_id, item_version"
                                + " FROM review WHERE id = ? AND workspace_id = ?",
                        scan.id(),
                        scan.workspaceId()))
                .containsEntry("kind", "SCAN")
                .containsEntry("setup_id", made.setup())
                .containsEntry("audience", "OPERATIONAL")
                .containsEntry("version_kind", "REPOSITORY_COMMIT")
                .containsEntry("origin", "REQUEST")
                .containsEntry("requested_by_id", accountId(upstream.admin()))
                .containsEntry("batch_id", null)
                .containsEntry("item_version", upstream.commit());
        assertThat(jdbc.queryForObject("SELECT budget_usd FROM review WHERE id = ?", BigDecimal.class, scan.id()))
                .isEqualByComparingTo(BUDGET);
        assertThat(made.first().problems())
                .singleElement()
                .satisfies(problem -> assertThat(problem.item().path()).isEqualTo("src/Util.java"));
        assertThat(reviews(upstream.workspace(), made.setup()))
                .as("one review for each key")
                .containsExactlyInAnyOrder(scan.id(), made.again().scan().id());
    }

    /**
     * Rows 1 and 5 of the parity proof: a setup that names a practice of the repository reviews it once, on the
     * repository at the commit, beside the files, and the review counts the two levels apart (ADR 0167 decision 5). A
     * second review of the same commit reuses the repository's result as it reuses the files'. A review that no setup
     * starts uses both levels too.
     */
    @Test
    void shouldReviewTheRepositoryOnceBesideItsFilesWhenTheSetupNamesAPracticeOfTheRepository() throws Exception {
        var made = history();
        var scan = made.first().scan();
        var files = made.files();
        var merge = made.merge();
        long repository = made.upstream().repository().itemId();

        assertThat(levels(scan))
                .as("only the practices that the setup selects")
                .containsExactlyInAnyOrder(files.getId() + " MEMBER", merge.getId() + " ITEM");
        assertThat(pairs(scan, merge))
                .as("one pair, on the repository itself")
                .singleElement()
                .satisfies(pair -> assertThat(pair)
                        .containsEntry("item_id", repository)
                        .containsEntry("item_version", made.upstream().commit())
                        .containsEntry("state", "JUDGED")
                        .containsEntry("outcome", "MET"));
        assertThat(pairs(scan, files))
                .extracting(pair -> pair.get("item_id"))
                .doesNotContain(repository)
                .hasSize(2);
        assertThat(made.first().judged())
                .containsExactlyInAnyOrder(
                        new Judged("clear-files", "src/Main.java"),
                        new Judged("clear-files", "src/Util.java"),
                        new Judged("merge-rule", ""));
        assertThat(made.first().coverage())
                .containsExactlyInAnyOrder(
                        new ReviewCoverageDTO(PracticeLevel.ITEM, new ReviewItemCountsDTO(1, 1, 0, 0, 0)),
                        new ReviewCoverageDTO(PracticeLevel.MEMBER, new ReviewItemCountsDTO(2, 2, 0, 0, 0)));

        var again = made.again().scan();
        assertThat(pairs(again, merge))
                .singleElement()
                .satisfies(pair -> assertThat(pair)
                        .containsEntry("item_id", repository)
                        .containsEntry("state", "REUSED")
                        .containsEntry("outcome", "MET"));
        assertThat(made.again().judged()).as("nothing is judged again").isEmpty();
        assertThat(baseline(again)).isEqualTo(scan.id());
        assertThat(jdbc.queryForList(
                        "SELECT p ->> 'practiceId' || ' ' || (p ->> 'comparison') FROM review r,"
                                + " jsonb_array_elements(r.report -> 'practices') p WHERE r.id = ? AND r.workspace_id = ?",
                        String.class,
                        again.id(),
                        again.workspaceId()))
                .as("the repository practice's standard is the same in both reviews, as the files' is")
                .containsExactlyInAnyOrder(files.getId() + " COMPARABLE", merge.getId() + " COMPARABLE");

        assertThat(levels(made.all().scan()))
                .as("a review without a setup")
                .containsExactlyInAnyOrder(
                        files.getId() + " MEMBER",
                        made.unselected().getId() + " MEMBER",
                        merge.getId() + " ITEM",
                        made.open().getId() + " ITEM",
                        made.unread().getId() + " ITEM");
        assertThat(made.all().judged()).extracting(Judged::practiceSlug).contains("clear-files", "merge-rule");
    }

    /**
     * Row 5: what the repository's capture cannot settle is Could not determine. A Not met that rests on a rule the
     * practice did not read is refused, so no such result exists, and the pair is withheld with its reason. The files'
     * SARIF run stays complete, because a gap of the repository's pair is not a gap of the files; the review's
     * coverage of the repository shows it.
     */
    @Test
    void shouldAnswerCouldNotDetermineForTheRepositoryAndRefuseANotMetOnARuleItDidNotRead() throws Exception {
        var made = history();

        assertThat(pairs(made.all().scan(), made.open()))
                .singleElement()
                .satisfies(pair -> assertThat(pair)
                        .containsEntry("state", "JUDGED")
                        .containsEntry("outcome", "COULD_NOT_DETERMINE"));

        var scan = made.all().scan();
        assertThat(pairs(scan, made.unread()))
                .as("the cited rule is no source that the capture holds")
                .singleElement()
                .satisfies(pair -> assertThat(pair)
                        .containsEntry("state", "WITHHELD")
                        .containsEntry("reason", "malformed_candidate")
                        .containsEntry("outcome", null));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM result WHERE workspace_id = ? AND practice_id = ?",
                        Long.class,
                        scan.workspaceId(),
                        made.unread().getId()))
                .as("no result of the repository practice exists, Not met or other")
                .isZero();
        assertThat(made.all().coverage())
                .containsExactlyInAnyOrder(
                        new ReviewCoverageDTO(PracticeLevel.ITEM, new ReviewItemCountsDTO(3, 2, 0, 1, 0)),
                        new ReviewCoverageDTO(PracticeLevel.MEMBER, new ReviewItemCountsDTO(4, 4, 0, 0, 0)));
        var run = mapper.readTree(rawSarif(scan)).path("runs").path(0);
        assertThat(run.path("invocations").path(0).path("executionSuccessful").asBoolean())
                .as("every file pair was reviewed")
                .isTrue();
        assertThat(run.path("properties").path("hephaestus").path("complete").asBoolean())
                .isTrue();
    }

    /**
     * With practices of the repository only, a review would list no file, so it is refused and records no review. A
     * recurring check counts the skipped repository under the reason of the refusal, so the admin looks at the practices.
     */
    @Test
    void shouldRefuseWhenEveryPracticeIsOfTheRepositoryItself() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n"));
        UUID setup = setup(
                upstream.workspace(),
                REPOSITORY,
                "OPERATIONAL",
                BUDGET,
                repositoryPractice(upstream.workspace(), "merge-rule"));

        assertRefused(
                () -> review(request(upstream, setup, UUID.randomUUID(), null)),
                ReviewRequestRejected.Reason.ITEM_INELIGIBLE);
        assertThat(reviews(upstream.workspace(), setup)).isEmpty();
        assertThatThrownBy(() -> scan(upstream, false)).isInstanceOfSatisfying(ReviewRequestRejected.class, refusal -> {
            assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.ITEM_INELIGIBLE);
            assertThat(refusal.eventReason()).isEqualTo(ReviewRequestReason.NO_ACTIVE_PRACTICE);
        });
    }

    /** A repository whose head is a later commit than the one that {@code upstream} names, and a practice of its files. */
    private record Refusing(Upstream upstream, Practice practice) {}

    private Refusing refusing() throws Exception {
        Refusing made = refusing;
        if (made != null) return made;
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n"));
        push(upstream, Map.of("src/Util.java", "class Util {}\n"));
        made = new Refusing(upstream, filePractice(upstream, "clear-files"));
        refusing = made;
        return made;
    }

    @Test
    void shouldRefuseTheRequestWhenItNamesAnotherBranchOrACommitThatIsNotTheHead() throws Exception {
        var upstream = refusing().upstream();
        UUID setup = setup(
                upstream.workspace(),
                REPOSITORY,
                "OPERATIONAL",
                BUDGET,
                refusing().practice());

        assertRefused(
                () -> review(request(upstream, setup, UUID.randomUUID(), upstream.commit())),
                ReviewRequestRejected.Reason.VERSION_CHANGED);
        assertRefused(
                () -> review(new SetupReviewRequest(
                        upstream.workspace().getId(),
                        setup,
                        new ReviewedItem.RepositoryCommit(upstream.repository().itemId(), "develop", null),
                        UUID.randomUUID(),
                        accountId(upstream.admin()))),
                ReviewRequestRejected.Reason.REF_UNSUPPORTED);
        assertThat(reviews(upstream.workspace(), setup)).isEmpty();
    }

    @Test
    void shouldRefuseEverySetupAlikeWhenItIsMissingElsewhereRemovedOrTurnedOff() throws Exception {
        var upstream = refusing().upstream();
        var practice = refusing().practice();
        var elsewhere = history();
        UUID removed = setup(upstream.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, practice);
        jdbc.update("UPDATE review_setup SET removed_at = now() WHERE id = ?", removed);
        UUID turnedOff = setup(upstream.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, practice);
        jdbc.update("UPDATE review_setup SET enabled = false WHERE id = ?", turnedOff);
        var otherOwner = elsewhere.upstream().workspace();
        UUID otherWorkspace = setup(otherOwner, REPOSITORY, "OPERATIONAL", BUDGET, elsewhere.files());

        for (UUID setup : List.of(UUID.randomUUID(), otherWorkspace, removed, turnedOff)) {
            assertThatThrownBy(() -> review(request(upstream, setup, UUID.randomUUID(), null)))
                    .isInstanceOfSatisfying(ReviewRequestRejected.class, refusal -> {
                        assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.SETUP_UNAVAILABLE);
                        assertThat(refusal.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                        assertThat(refusal.getBody().getDetail()).isEqualTo("This review setup does not exist.");
                    });
            assertThat(reviews(upstream.workspace(), setup)).isEmpty();
        }
        assertThat(reviews(otherOwner, otherWorkspace)).isEmpty();
    }

    @Test
    void shouldRefuseTheSetupWhenItCannotReviewARepository() throws Exception {
        var upstream = refusing().upstream();
        var workspace = upstream.workspace();
        var practice = refusing().practice();
        var refusals = Map.of(
                setup(workspace, "team.board", "OPERATIONAL", BUDGET, practice),
                ReviewRequestRejected.Reason.ITEM_INELIGIBLE,
                setup(workspace, REPOSITORY, "OPERATIONAL", null, practice),
                ReviewRequestRejected.Reason.SETUP_UNSUPPORTED,
                setup(workspace, REPOSITORY, "OPERATIONAL", BUDGET),
                ReviewRequestRejected.Reason.SETUP_UNSUPPORTED,
                setup(workspace, REPOSITORY, "TEAM", BUDGET, practice),
                ReviewRequestRejected.Reason.SETUP_UNSUPPORTED,
                setup(workspace, REPOSITORY, "PERSONAL", BUDGET, practice),
                ReviewRequestRejected.Reason.SETUP_UNSUPPORTED);

        refusals.forEach((setup, reason) -> {
            assertRefused(() -> review(request(upstream, setup, UUID.randomUUID(), null)), reason);
            assertThat(reviews(workspace, setup)).isEmpty();
        });
    }

    @Test
    void shouldRefuseASubmittedVersionOfASetupThatIsNotATeamsSetup() throws Exception {
        var upstream = refusing().upstream();
        UUID setup = setup(
                upstream.workspace(),
                "team.board",
                "OPERATIONAL",
                null,
                refusing().practice());

        assertRefused(
                () -> review(new SetupReviewRequest(
                        upstream.workspace().getId(),
                        setup,
                        new ReviewedItem.SubmittedVersion(UUID.randomUUID()),
                        UUID.randomUUID(),
                        accountId(upstream.admin()))),
                ReviewRequestRejected.Reason.SETUP_UNSUPPORTED);
        assertThat(reviews(upstream.workspace(), setup)).isEmpty();
    }

    private List<@Nullable String> levels(Scan scan) {
        return jdbc.queryForList(
                "SELECT practice_id || ' ' || level FROM review_practice WHERE review_id = ? AND workspace_id = ?",
                String.class,
                scan.id(),
                scan.workspaceId());
    }

    /** The pairs of {@code practice} in the review, each with its item, state, reason and the outcome of its result. */
    private List<Map<String, @Nullable Object>> pairs(Scan scan, Practice practice) {
        return jdbc.queryForList(
                "SELECT ri.item_id, ri.item_version, ri.state, ri.reason, r.outcome FROM review_item ri"
                        + " LEFT JOIN result r ON r.id = ri.result_id AND r.workspace_id = ri.workspace_id"
                        + " WHERE ri.review_id = ? AND ri.workspace_id = ? AND ri.practice_id = ?",
                scan.id(),
                scan.workspaceId(),
                practice.getId());
    }

    private List<ReviewCoverageDTO> coverage(Scan scan) {
        return summaries
                .summary(reviewRows
                        .findByIdAndWorkspaceId(scan.id(), scan.workspaceId())
                        .orElseThrow())
                .coverage();
    }

    private Practice filePractice(Upstream upstream, String slug) {
        return practice(upstream.workspace(), slug, List.of("src/**"), List.of());
    }

    private SetupReviewRequest request(Upstream upstream, UUID setup, UUID key, @Nullable String commit) {
        return new SetupReviewRequest(
                upstream.workspace().getId(),
                setup,
                new ReviewedItem.RepositoryCommit(upstream.repository().itemId(), null, commit),
                key,
                accountId(upstream.admin()));
    }

    private List<@Nullable UUID> reviews(Workspace workspace, UUID setup) {
        return jdbc.queryForList(
                "SELECT id FROM review WHERE setup_id = ? AND workspace_id = ?", UUID.class, setup, workspace.getId());
    }

    private static void assertRefused(Runnable request, ReviewRequestRejected.Reason reason) {
        assertThatThrownBy(request::run)
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        refusal -> assertThat(refusal.reason()).isEqualTo(reason));
    }
}
