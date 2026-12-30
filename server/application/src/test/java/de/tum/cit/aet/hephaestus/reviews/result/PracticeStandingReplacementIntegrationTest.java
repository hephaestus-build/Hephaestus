package de.tum.cit.aet.hephaestus.reviews.result;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.AbstractResultAdmissionIntegrationTest;
import de.tum.cit.aet.hephaestus.reviews.review.MonitoredPullRequestData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewAdmissionData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.NoLongerHolds;
import de.tum.cit.aet.hephaestus.reviews.spi.PracticeStanding;
import de.tum.cit.aet.hephaestus.reviews.spi.ProcessingStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRuntimeSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.StandingBasis;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.AuthorAssociation;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueComment;
import de.tum.cit.aet.hephaestus.work.scm.domain.issuecomment.IssueCommentRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** The migration fixture is controlled; subsequent replacement and standing reads use their real owners. */
class PracticeStandingReplacementIntegrationTest extends AbstractResultAdmissionIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    MonitoredPullRequestData monitoredPullRequests;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    ResultStore store;

    @Autowired
    ResultRepository results;

    @Autowired
    ResultsNow now;

    @Autowired
    PracticeStandingService standings;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PlatformTransactionManager transactions;

    @Autowired
    UserRepository users;

    @Autowired
    IdentityProviderRepository providers;

    @Autowired
    IdentityRepository identities;

    @Autowired
    PullRequestRepository pulls;

    @Autowired
    IssueCommentRepository comments;

    ReviewIntegrationData.Scenario scenario;

    String itemVersion;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = monitoredPullRequests.of(data.scenario());
        itemVersion = productItems
                .pin(
                        productItems.require(
                                scenario.workspace().getId(), scenario.item().getId()),
                        null)
                .version()
                .value();
        when(custody.find(anyLong(), anyList()))
                .thenAnswer(call -> new HistoryCustody(true, false, List.of(), List.of(), call.getArgument(1)));
    }

    @ParameterizedTest
    @EnumSource(
            value = ResultOutcome.class,
            names = {"DOES_NOT_APPLY", "COULD_NOT_DETERMINE"})
    void shouldKeepHistoricalAssessmentAfterARequestedNonVerdictReallyReplacesIt(ResultOutcome outcome) {
        var earlier = historicalLiveAssessment();
        var replacement = admit(outcome, Objects.requireNonNull(earlier.getRevision()));
        assertOnlyReplaced(earlier, replacement);

        var practice = snapshot();
        assertThat(practice.dto().standing()).isEqualTo(PracticeStanding.STRENGTH);
        assertThat(practice.dto().basis()).isEqualTo(StandingBasis.EARLIER_REVIEWS);
        assertThat(practice.evidence()).extracting(view -> view.result().id()).containsExactly(earlier.getId());
        assertThat(practice.dto().strengths()).isEmpty();
        assertThat(practice.dto().toWorkOn()).isEmpty();
        assertThat(practice.dto().direction()).isNull();
        assertThat(practice.dto().trendSupport()).isNull();
        assertThat(practice.liveRuns()).isEmpty();
    }

    @Test
    void shouldPreferAQualifiedCurrentVerdictToTheHistoricalAssessment() {
        var earlier = historicalLiveAssessment();
        var replacement = admit(ResultOutcome.NOT_MET, Objects.requireNonNull(earlier.getRevision()));
        assertOnlyReplaced(earlier, replacement);
        var practice = snapshot();
        assertThat(practice.dto().basis()).isEqualTo(StandingBasis.CURRENT_REVIEWS);
        assertThat(practice.evidence()).extracting(view -> view.result().id()).containsExactly(replacement.getId());
        assertThat(practice.dto().toWorkOn())
                .extracting(result -> result.resultId())
                .containsExactly(replacement.getId());
    }

    @Test
    void shouldUseTheSameCurrentStandingForConversationWhenProcessingIsAuthorized() {
        var result = admit(ResultOutcome.NOT_MET, itemVersion);
        var human = snapshot();
        var processing = processingSnapshot();

        assertThat(processing.dto()).isEqualTo(human.dto());
        assertThat(processing.dto().basis()).isEqualTo(StandingBasis.CURRENT_REVIEWS);
        assertThat(processing.evidence()).extracting(view -> view.result().id()).containsExactly(result.getId());
        assertThat(processing.dto().toWorkOn())
                .extracting(row -> row.resultId())
                .containsExactly(result.getId());
    }

    @Test
    void shouldKeepANoAiDevelopersStandingHumanOnly() {
        var result = admit(ResultOutcome.MET, itemVersion);
        assertThat(processingSnapshot().dto().standing()).isEqualTo(PracticeStanding.STRENGTH);
        jdbc.update(
                "UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?",
                scenario.account().getId());

        assertThat(snapshot().dto().standing()).isEqualTo(PracticeStanding.STRENGTH);
        assertThat(snapshot().evidence()).extracting(view -> view.result().id()).containsExactly(result.getId());
        assertNotProcessed();
    }

    @Test
    void shouldKeepAMigratedStandingHumanOnly() {
        var earlier = historicalLiveAssessment();
        assertThat(snapshot().dto().basis()).isEqualTo(StandingBasis.EARLIER_REVIEWS);
        assertThat(snapshot().evidence()).extracting(view -> view.result().id()).containsExactly(earlier.getId());
        assertNotProcessed();
    }

    @Test
    void shouldRefuseConversationOverAnotherContributorsNoAiChoice() {
        var result = admit(ResultOutcome.MET, itemVersion);
        assertThat(processingSnapshot().dto().standing()).isEqualTo(PracticeStanding.STRENGTH);
        var pull = pulls.findById(Objects.requireNonNull(scenario.item().getSourceId()))
                .orElseThrow();
        var contributor = data.member(scenario.workspace().getId());
        var provider = providers.findById(pull.getProviderId()).orElseThrow();
        var nativeUser = users.saveAndFlush(TestUserFactory.createUser(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), "standing-commenter", provider));
        var identity = new Identity();
        identity.setAccount(contributor);
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(nativeUser.getNativeId().toString());
        identities.saveAndFlush(identity);
        var comment = new IssueComment();
        comment.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        comment.setProviderId(Objects.requireNonNull(provider.getId()));
        comment.setBody("An owned contribution.");
        comment.setHtmlUrl(pull.getHtmlUrl() + "#issuecomment-1");
        comment.setAuthorAssociation(AuthorAssociation.MEMBER);
        comment.setAuthor(nativeUser);
        comment.setIssue(pull);
        comment.setCreatedAt(Instant.now());
        comment.setUpdatedAt(Instant.now());
        comments.saveAndFlush(comment);
        jdbc.update("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=?", contributor.getId());

        assertThat(snapshot().dto().standing()).isEqualTo(PracticeStanding.STRENGTH);
        assertThat(snapshot().evidence()).extracting(view -> view.result().id()).containsExactly(result.getId());
        assertNotProcessed();
    }

    private void assertNotProcessed() {
        var processing = processingSnapshot();
        assertThat(processing.dto().standing()).isEqualTo(PracticeStanding.NOT_OBSERVED);
        assertThat(processing.dto().basis()).isNull();
        assertThat(processing.evidence()).isEmpty();
        assertThat(processing.liveRuns()).isEmpty();
        assertThat(processing.dto().strengths()).isEmpty();
        assertThat(processing.dto().toWorkOn()).isEmpty();
    }

    @Test
    void shouldKeepTheLiveStandingAfterAWorkChangeThatNoReviewFollowed() {
        var live = asLive(admit(ResultOutcome.NOT_MET, itemVersion));
        var before = snapshot();
        assertThat(before.liveRuns()).extracting(view -> view.result().id()).containsExactly(live.getId());

        var pull = pulls.findById(Objects.requireNonNull(scenario.item().getSourceId()))
                .orElseThrow();
        pull.setBody("Another change.");
        pulls.saveAndFlush(pull);
        assertThat(now.lapsed(scenario.workspace().getId(), List.of(live)))
                .isEqualTo(Map.of(live.getId(), NoLongerHolds.WORK_CHANGED));

        var after = snapshot();
        assertThat(after.dto().standing()).isEqualTo(before.dto().standing());
        assertThat(after.dto().basis()).isEqualTo(StandingBasis.CURRENT_REVIEWS);
        assertThat(after.liveRuns()).extracting(view -> view.result().id()).containsExactly(live.getId());
        // A result of changed work proves nothing current: it is not quoted, and Hephaestus does not read it.
        assertThat(after.dto().toWorkOn()).isEmpty();
        assertThat(processingSnapshot().liveRuns()).isEmpty();
    }

    /** A deletion of the newer result, as by an erasure, does not bring the older statement back. */
    @Test
    void shouldNotStandOnAResultWhoseNewerResultIsDeleted() {
        var older = asLive(admit(ResultOutcome.NOT_MET, itemVersion));
        var newer = asLive(admit(ResultOutcome.MET, itemVersion));
        assertOnlyReplaced(older, newer);
        long workspace = scenario.workspace().getId();
        var deleted = new UUID[] {newer.getId()};

        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            results.keepReplaced(workspace, deleted);
            assertThat(results.deleteWithoutFeedbackBasis(workspace, deleted)).isOne();
        });

        var practice = snapshot();
        assertThat(practice.evidence()).isEmpty();
        assertThat(practice.liveRuns()).isEmpty();
        assertThat(practice.dto().toWorkOn()).isEmpty();
        assertThat(now.holdsNow(workspace, older.getItemId(), older.getPracticeId(), older.about()))
                .isEmpty();
    }

    private void assertOnlyReplaced(Result earlier, Result replacement) {
        assertThat(results.findReplacedIds(
                        scenario.workspace().getId(), new UUID[] {earlier.getId(), replacement.getId()}))
                .containsExactly(earlier.getId());
    }

    private Result historicalLiveAssessment() {
        var at = Instant.now().minusSeconds(60);
        var earlier = data.result(scenario, ResultOutcome.MET, at, at, itemVersion);
        // Only migration creates v0 facts. Set up its historical origin before exercising real admission;
        // no product assertion runs with the guards disabled.
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(
                    "UPDATE result SET evidence_version=0 WHERE workspace_id=? AND id=?",
                    scenario.workspace().getId(),
                    earlier.getId());
            jdbc.update(
                    "UPDATE review SET origin='EVENT',requested_by_id=NULL WHERE workspace_id=? AND id=?",
                    scenario.workspace().getId(),
                    earlier.getReviewId());
        });
        assertThat(snapshot().dto().basis()).isEqualTo(StandingBasis.EARLIER_REVIEWS);
        return results.findById(earlier.getId()).orElseThrow();
    }

    // Admission in this test records a requested review; a live review comes from an event.
    private Result asLive(Result result) {
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role=replica");
            jdbc.update(
                    "UPDATE review SET origin='EVENT',requested_by_id=NULL WHERE workspace_id=? AND id=?",
                    scenario.workspace().getId(),
                    result.getReviewId());
        });
        return results.findById(result.getId()).orElseThrow();
    }

    private Result admit(ResultOutcome outcome, String itemVersion) {
        var pending =
                admissions.pending(scenario, Instant.now(), scenario.account().getId(), itemVersion);
        admissions.running(pending, 0);
        when(runtime.runtime(scenario.workspace().getId(), pending.review().getId()))
                .thenReturn(Optional.of(new ReviewRuntimeSnapshot(List.of(new ReviewJobSnapshot(
                        pending.jobId(),
                        ReviewJobStatus.RUNNING,
                        0,
                        ProcessingStatus.PENDING,
                        Instant.now(),
                        Instant.now(),
                        null,
                        null,
                        "standing-replacement")))));
        var receipt = store.admit(
                scenario.workspace().getId(),
                pending.review().getId(),
                pending.jobId(),
                0,
                List.of(admissions.candidate(pending, outcome)));
        assertThat(receipt.withheldItems()).isEmpty();
        assertThat(receipt.resultIds()).hasSize(1);
        return results.findById(receipt.resultIds().getFirst()).orElseThrow();
    }

    private PracticeStandingService.StandingSnapshot.PracticeStandingSnapshot processingSnapshot() {
        var snapshot = standings
                .getProcessingStandingSnapshots(
                        scenario.workspace().getId(),
                        Objects.requireNonNull(scenario.account().getId()),
                        List.of(Instant.now()))
                .getFirst();
        return Objects.requireNonNull(
                snapshot.practices().get(scenario.practice().getSlug()));
    }

    private PracticeStandingService.StandingSnapshot.PracticeStandingSnapshot snapshot() {
        var snapshot = standings
                .getStandingSnapshots(
                        scenario.workspace().getId(),
                        Objects.requireNonNull(scenario.account().getId()),
                        List.of(Instant.now()))
                .getFirst();
        return Objects.requireNonNull(
                snapshot.practices().get(scenario.practice().getSlug()));
    }
}
