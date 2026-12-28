package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSandboxStub.Judged;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSandboxStub.Judgement;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewCoverageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.dto.ReviewItemCountsDTO;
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

    @Autowired
    private ReviewSummaryQueryService summaries;

    @Autowired
    private ReviewRepository reviewRows;

    @Test
    void shouldRecordTheSetupOnARequestedReviewWhenItClosesWithItsReport() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n", "src/Util.java", "class Util {}\n"));
        var selected = practice(upstream.workspace(), "clear-files", List.of("src/**"), List.of());
        practice(upstream.workspace(), "not-selected", List.of("src/**"), List.of());
        UUID setup = setup(upstream.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, selected);
        sandbox.judgeFiles((slug, path) ->
                path.equals("src/Util.java") ? Judgement.notMet("Name what the helper is for") : Judgement.met());

        var scan = review(request(upstream, setup, UUID.randomUUID(), null));

        assertThat(awaitClosed(scan)).as("%s", sandbox.calls).containsEntry("status", "COMPLETE");
        assertThat(jdbc.queryForMap(
                        "SELECT kind, setup_id, audience, version_kind, origin, requested_by_id, batch_id, item_version"
                                + " FROM review WHERE id = ? AND workspace_id = ?",
                        scan.id(),
                        scan.workspaceId()))
                .containsEntry("kind", "SCAN")
                .containsEntry("setup_id", setup)
                .containsEntry("audience", "OPERATIONAL")
                .containsEntry("version_kind", "REPOSITORY_COMMIT")
                .containsEntry("origin", "REQUEST")
                .containsEntry("requested_by_id", accountId(upstream.admin()))
                .containsEntry("batch_id", null)
                .containsEntry("item_version", upstream.commit());
        assertThat(jdbc.queryForObject("SELECT budget_usd FROM review WHERE id = ?", BigDecimal.class, scan.id()))
                .isEqualByComparingTo(BUDGET);
        assertThat(jdbc.queryForList(
                        "SELECT practice_id || ' ' || level FROM review_practice"
                                + " WHERE review_id = ? AND workspace_id = ?",
                        String.class,
                        scan.id(),
                        scan.workspaceId()))
                .as("a scan reviews each listed file with a practice that names its files")
                .containsExactly(selected.getId() + " MEMBER");
        assertThat(sandbox.judged)
                .containsExactlyInAnyOrder(
                        new Judged("clear-files", "src/Main.java"), new Judged("clear-files", "src/Util.java"));
        assertThat(problems(scan))
                .singleElement()
                .satisfies(problem -> assertThat(problem.item().path()).isEqualTo("src/Util.java"));
    }

    /**
     * Rows 1 and 5 of the parity proof: a setup that names a practice of the repository reviews it once, on the
     * repository at the commit, beside the files, and the review counts the two levels apart (ADR 0167 decision 5). A
     * second review of the same commit reuses the repository's result as it reuses the files'.
     */
    @Test
    void shouldReviewTheRepositoryOnceBesideItsFilesWhenTheSetupNamesAPracticeOfTheRepository() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n", "src/Util.java", "class Util {}\n"));
        var files = filePractice(upstream);
        var merge = repositoryPractice(upstream.workspace(), "merge-rule");
        UUID setup = setup(upstream.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, files, merge);
        sandbox.judgeFiles((slug, path) -> Judgement.met());

        var scan = review(request(upstream, setup, UUID.randomUUID(), null));

        assertThat(awaitClosed(scan)).as("%s", sandbox.calls).containsEntry("status", "COMPLETE");
        assertThat(levels(scan)).containsExactlyInAnyOrder(files.getId() + " MEMBER", merge.getId() + " ITEM");
        assertThat(pairs(scan, merge))
                .as("one pair, on the repository itself")
                .singleElement()
                .satisfies(pair -> assertThat(pair)
                        .containsEntry("item_id", upstream.repository().itemId())
                        .containsEntry("item_version", upstream.commit())
                        .containsEntry("state", "JUDGED")
                        .containsEntry("outcome", "MET"));
        assertThat(pairs(scan, files))
                .extracting(pair -> pair.get("item_id"))
                .doesNotContain(upstream.repository().itemId())
                .hasSize(2);
        assertThat(sandbox.judged)
                .containsExactlyInAnyOrder(
                        new Judged("clear-files", "src/Main.java"),
                        new Judged("clear-files", "src/Util.java"),
                        new Judged("merge-rule", ""));
        assertThat(coverage(scan))
                .containsExactlyInAnyOrder(
                        new ReviewCoverageDTO(PracticeLevel.ITEM, new ReviewItemCountsDTO(1, 1, 0, 0)),
                        new ReviewCoverageDTO(PracticeLevel.MEMBER, new ReviewItemCountsDTO(2, 2, 0, 0)));

        sandbox.judgeFiles((slug, path) -> Judgement.met());
        var again = review(request(upstream, setup, UUID.randomUUID(), null));

        assertThat(awaitClosed(again)).as("%s", sandbox.calls).containsEntry("status", "COMPLETE");
        assertThat(pairs(again, merge))
                .singleElement()
                .satisfies(pair -> assertThat(pair)
                        .containsEntry("item_id", upstream.repository().itemId())
                        .containsEntry("state", "JUDGED")
                        .containsEntry("outcome", "MET"));
        assertThat(sandbox.judged)
                .containsExactlyInAnyOrder(
                        new Judged("clear-files", "src/Main.java"),
                        new Judged("clear-files", "src/Util.java"),
                        new Judged("merge-rule", ""));
        assertThat(baseline(again)).isEqualTo(scan.id());
        assertThat(jdbc.queryForList(
                        "SELECT p ->> 'practiceId' || ' ' || (p ->> 'comparison') FROM review r,"
                                + " jsonb_array_elements(r.report -> 'practices') p WHERE r.id = ? AND r.workspace_id = ?",
                        String.class,
                        again.id(),
                        again.workspaceId()))
                .as("the repository practice's standard is the same in both reviews, as the files' is")
                .containsExactlyInAnyOrder(files.getId() + " COMPARABLE", merge.getId() + " COMPARABLE");
    }

    /**
     * Row 5: what the repository's capture cannot settle is Could not determine. A Not met that rests on a rule the
     * practice did not read is refused, so no such result exists, and the pair is withheld with its reason. The files'
     * SARIF run stays complete, because a gap of the repository's pair is not a gap of the files; the review's
     * coverage of the repository shows it.
     */
    @Test
    void shouldAnswerCouldNotDetermineForTheRepositoryAndRefuseANotMetOnARuleItDidNotRead() throws Exception {
        var open = upstream(Map.of("src/Main.java", "class Main {}\n"));
        var openMerge = repositoryPractice(open.workspace(), "merge-rule");
        UUID openSetup = setup(open.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, filePractice(open), openMerge);
        sandbox.judgeFiles((slug, path) -> Judgement.met());
        sandbox.judgeRepository(slug -> Judgement.couldNotDetermine("Which checks must pass before a merge?"));

        var undetermined = review(request(open, openSetup, UUID.randomUUID(), null));

        assertThat(awaitClosed(undetermined)).as("%s", sandbox.calls).containsEntry("status", "COMPLETE");
        assertThat(pairs(undetermined, openMerge))
                .singleElement()
                .satisfies(pair -> assertThat(pair)
                        .containsEntry("state", "JUDGED")
                        .containsEntry("outcome", "COULD_NOT_DETERMINE"));

        var refused = upstream(Map.of("src/Main.java", "class Main {}\n", "src/Util.java", "class Util {}\n"));
        var refusedFiles = filePractice(refused);
        var refusedMerge = repositoryPractice(refused.workspace(), "merge-rule");
        UUID refusedSetup = setup(refused.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, refusedFiles, refusedMerge);
        sandbox.judgeFiles((slug, path) -> Judgement.met());
        sandbox.judgeRepository(
                slug -> Judgement.notMetCiting("A change merges without its checks", "scm.repository.merge-rule"));

        var withheld = review(request(refused, refusedSetup, UUID.randomUUID(), null));

        assertThat(awaitClosed(withheld)).as("%s", sandbox.calls).containsEntry("status", "PARTIAL");
        assertThat(pairs(withheld, refusedMerge))
                .as("the cited rule is no source that the capture holds")
                .singleElement()
                .satisfies(pair -> assertThat(pair)
                        .containsEntry("state", "WITHHELD")
                        .containsEntry("reason", "malformed_candidate")
                        .containsEntry("outcome", null));
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM result WHERE workspace_id = ? AND practice_id = ?",
                        Long.class,
                        refused.workspace().getId(),
                        refusedMerge.getId()))
                .as("no result of the repository practice exists, Not met or other")
                .isZero();
        assertThat(coverage(withheld))
                .containsExactlyInAnyOrder(
                        new ReviewCoverageDTO(PracticeLevel.ITEM, new ReviewItemCountsDTO(1, 0, 1, 0)),
                        new ReviewCoverageDTO(PracticeLevel.MEMBER, new ReviewItemCountsDTO(2, 2, 0, 0)));
        var run = mapper.readTree(rawSarif(withheld)).path("runs").path(0);
        assertThat(run.path("invocations").path(0).path("executionSuccessful").asBoolean())
                .as("every file pair was reviewed")
                .isTrue();
        assertThat(run.path("properties").path("hephaestus").path("complete").asBoolean())
                .isTrue();
    }

    /**
     * A budget that one file spends leaves the next file and the repository's pair not reviewed. The review is
     * partial, each level counts its own gap, and the files' SARIF run is incomplete, as it is without a practice of
     * the repository.
     */
    @Test
    void shouldLeaveTheRepositoryNotReviewedAndTheFilesRunIncompleteWhenTheBudgetEndsFirst() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n", "src/Util.java", "class Util {}\n"));
        var merge = repositoryPractice(upstream.workspace(), "merge-rule");
        UUID setup =
                setup(upstream.workspace(), REPOSITORY, "OPERATIONAL", oneFileBudget(), filePractice(upstream), merge);
        sandbox.judgeFiles((slug, path) -> Judgement.met());

        var scan = review(request(upstream, setup, UUID.randomUUID(), null));

        assertThat(awaitClosed(scan)).as("%s", sandbox.calls).containsEntry("status", "PARTIAL");
        assertThat(pairs(scan, merge))
                .singleElement()
                .satisfies(pair -> assertThat(pair)
                        .containsEntry("item_id", upstream.repository().itemId())
                        .containsEntry("outcome", null));
        assertThat(sandbox.judged).singleElement().isEqualTo(new Judged("clear-files", "src/Main.java"));
        assertThat(coverage(scan))
                .containsExactlyInAnyOrder(
                        new ReviewCoverageDTO(PracticeLevel.ITEM, new ReviewItemCountsDTO(1, 0, 0, 1)),
                        new ReviewCoverageDTO(PracticeLevel.MEMBER, new ReviewItemCountsDTO(2, 1, 0, 1)));
        var run = mapper.readTree(rawSarif(scan)).path("runs").path(0);
        assertThat(run.path("invocations").path(0).path("executionSuccessful").asBoolean())
                .isFalse();
        assertThat(run.path("properties").path("hephaestus").path("complete").asBoolean())
                .isFalse();
    }

    /** A setup only of practices of the repository would list no file, so it is refused and records no review. */
    @Test
    void shouldRefuseASetupWhosePracticesAreAllOfTheRepository() throws Exception {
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
    }

    /** A review that no setup starts uses both levels: the practices of the files, and those of the repository itself. */
    @Test
    void shouldReviewTheRepositoryItselfBesideItsFilesWhenNoSetupStartsTheReview() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n"));
        var files = filePractice(upstream);
        var merge = repositoryPractice(upstream.workspace(), "merge-rule");
        sandbox.judgeFiles((slug, path) -> Judgement.met());

        var all = scan(upstream, false);

        assertThat(awaitClosed(all)).as("%s", sandbox.calls).containsEntry("status", "COMPLETE");
        assertThat(levels(all)).containsExactlyInAnyOrder(files.getId() + " MEMBER", merge.getId() + " ITEM");
        assertThat(sandbox.judged).extracting(Judged::practiceSlug).contains("clear-files", "merge-rule");
    }

    /** A recurring check counts the skipped repository under this reason, so the admin looks at the practices. */
    @Test
    void shouldNameThePracticesAsTheReasonWhenOnlyTheRepositoryItselfHasAPractice() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n"));
        repositoryPractice(upstream.workspace(), "merge-rule");

        assertThatThrownBy(() -> scan(upstream, false)).isInstanceOfSatisfying(ReviewRequestRejected.class, refusal -> {
            assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.ITEM_INELIGIBLE);
            assertThat(refusal.eventReason()).isEqualTo(ReviewRequestReason.NO_ACTIVE_PRACTICE);
        });
    }

    @Test
    void shouldReturnTheSameReviewWhenTheKeyRepeatsAndRefuseTheKeyWhenTheInputDiffers() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n"));
        UUID setup = setup(upstream.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, filePractice(upstream));
        sandbox.judgeFiles((slug, path) -> Judgement.met());
        UUID key = UUID.randomUUID();

        var scan = review(request(upstream, setup, key, null));

        assertThat(review(request(upstream, setup, key, null))).isEqualTo(scan);
        assertRefused(
                () -> review(request(upstream, setup, key, upstream.commit())),
                ReviewRequestRejected.Reason.REQUEST_CONFLICT);
        assertThat(awaitClosed(scan)).as("%s", sandbox.calls).containsEntry("status", "COMPLETE");
        assertThat(reviews(upstream.workspace(), setup)).containsExactly(scan.id());
    }

    @Test
    void shouldRefuseTheRequestWhenItNamesAnotherBranchOrACommitThatIsNotTheHead() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n"));
        push(upstream, Map.of("src/Util.java", "class Util {}\n"));
        UUID setup = setup(upstream.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, filePractice(upstream));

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
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n"));
        var practice = filePractice(upstream);
        var elsewhere = upstream(Map.of("src/Main.java", "class Main {}\n"));
        UUID removed = setup(upstream.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, practice);
        jdbc.update("UPDATE review_setup SET removed_at = now() WHERE id = ?", removed);
        UUID turnedOff = setup(upstream.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, practice);
        jdbc.update("UPDATE review_setup SET enabled = false WHERE id = ?", turnedOff);
        UUID otherWorkspace = setup(elsewhere.workspace(), REPOSITORY, "OPERATIONAL", BUDGET, filePractice(elsewhere));

        for (UUID setup : List.of(UUID.randomUUID(), otherWorkspace, removed, turnedOff)) {
            assertThatThrownBy(() -> review(request(upstream, setup, UUID.randomUUID(), null)))
                    .isInstanceOfSatisfying(ReviewRequestRejected.class, refusal -> {
                        assertThat(refusal.reason()).isEqualTo(ReviewRequestRejected.Reason.SETUP_UNAVAILABLE);
                        assertThat(refusal.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
                        assertThat(refusal.getBody().getDetail()).isEqualTo("This review setup does not exist.");
                    });
            assertThat(reviews(upstream.workspace(), setup)).isEmpty();
        }
        assertThat(reviews(elsewhere.workspace(), otherWorkspace)).isEmpty();
    }

    @Test
    void shouldRefuseTheSetupWhenItCannotReviewARepository() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n"));
        var workspace = upstream.workspace();
        var practice = filePractice(upstream);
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
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n"));
        UUID setup = setup(upstream.workspace(), "team.board", "OPERATIONAL", null, filePractice(upstream));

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

    private Practice filePractice(Upstream upstream) {
        return practice(upstream.workspace(), "clear-files", List.of("src/**"), List.of());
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
