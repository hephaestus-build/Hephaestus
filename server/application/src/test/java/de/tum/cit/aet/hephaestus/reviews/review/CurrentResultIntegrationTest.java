package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.practices.contract.ReviewDigests;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.practices.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeQuestion;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.adapter.ResultAccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultClaimWriter;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.reviews.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/** Which result of a practice, work and person counts as current, and what a later review does with it. */
@Transactional
class CurrentResultIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    ResultClaimWriter writer;

    @Autowired
    ResultRepository results;

    @Autowired
    ResultAccountAbsorptionContributor absorption;

    @Autowired
    AccountRepository accounts;

    @Autowired
    ReviewReadinessEdge readiness;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    ReviewDigests reviewDigests;

    @Autowired
    ReviewPracticeQueries practiceQueries;

    @Autowired
    JdbcClient jdbc;

    Scenario s;
    long ws;
    long developer;
    Instant now;

    @BeforeEach
    void setUp() {
        s = data.scenario();
        ws = Objects.requireNonNull(s.workspace().getId());
        developer = Objects.requireNonNull(s.account().getId());
        now = Instant.now();
    }

    @Test
    void shouldReplaceAnEarlierCurrentResultAndOutrankALateOne() {
        var first = claim(now.minusSeconds(40));
        var newer = claim(now.minusSeconds(30));
        var late = claim(now.minusSeconds(60));

        assertThat(endReason(first)).isEqualTo(ResultEndReason.REPLACED.name());
        assertThat(endReason(late)).isEqualTo(ResultEndReason.OUTRANKED.name());
        assertThat(results.findCurrentClaim(ws, practice(), item(), developer))
                .map(Result::getId)
                .contains(newer.getId());
    }

    @Test
    void shouldReuseThePinnedResultAfterADeliveryEditButNotAfterANewQuestion() {
        var earlier = data.result(s, ResultOutcome.MET, now.minusSeconds(20));
        var practice = s.practice();
        var original = practice.getCurrentVersion();
        var deliveryEdit = DefinitionTestFixtures.withLineNotes(versions.definitionOf(original), false);
        versions.append(practice, deliveryEdit, developer);
        var reader = data.activeReview(s, developer, ReviewStatus.QUEUED, now, null);
        assertThat(reuse(reader.getId(), reader.getItemVersion()))
                .map(Result::getPracticeVersionId)
                .contains(earlier.getPracticeVersionId());
        assertThat(earlier.getPracticeVersionId()).isEqualTo(original.getId());

        versions.append(
                practice,
                DefinitionTestFixtures.withQuestions(
                        deliveryEdit, List.of(new PracticeQuestion("purpose", "Does the description explain why?"))),
                developer);
        var changed = data.activeReview(s, developer, ReviewStatus.QUEUED, now.plusSeconds(1), null);
        assertThat(reuse(changed.getId(), changed.getItemVersion())).isEmpty();
    }

    @Test
    void shouldCompareAcrossEngineBuildsButReuseOnlyWithinOneBuild() {
        var earlier = data.result(s, ResultOutcome.NOT_MET, now.minusSeconds(30));
        var reader = data.activeReview(s, developer, ReviewStatus.QUEUED, now, null);
        assertThat(reuse(reader.getId(), reader.getItemVersion())).isPresent();
        jdbc.sql("""
                UPDATE review_practice SET method = jsonb_set(method, '{engineBuild}', to_jsonb(repeat('0',64)))
                WHERE workspace_id=:ws AND review_id=:review
                """).param("ws", ws).param("review", earlier.getReviewId()).update();
        assertThat(reuse(reader.getId(), reader.getItemVersion())).isEmpty();
        jdbc.sql("""
                UPDATE result SET ended_at=GREATEST(recorded_at,:at), end_reason='WORK_CHANGED'
                WHERE workspace_id=:ws AND id=:id
                """)
                .param("at", Timestamp.from(now.minusSeconds(25)))
                .param("ws", ws)
                .param("id", earlier.getId())
                .update();
        var later = data.result(s, ResultOutcome.NOT_MET, now.minusSeconds(10));
        assertThat(results.findPreviousComparable(
                        ws, later.getId(), List.of(Objects.requireNonNull(later.getPracticeVersionId()))))
                .map(Result::getId)
                .contains(earlier.getId());
    }

    @Test
    void shouldSkipOnlyThePracticeWhoseReviewDigestAndWorkAreCurrent() {
        var earlier = data.result(s, ResultOutcome.MET, now.minusSeconds(20));
        var pinned = ItemFixtures.snapshot(
                        new ItemRef(ws, item(), s.item().getKind(), s.item().getSourceId(), null, null), Map.of())
                .version(new ItemVersion(version(), null))
                .build();
        var occasion = Set.of(new ItemEventName("scm.pull_request.closed"));
        var current = Map.of(earlier.getId(), Currentness.CURRENT);
        var definition = versions.definitionOf(s.practice().getCurrentVersion());
        versions.append(s.practice(), DefinitionTestFixtures.withLineNotes(definition, false), developer);

        assertThatThrownBy(() -> readiness.pending(pinned, occasion, selected(), current))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        rejection ->
                                assertThat(rejection.eventReason()).isEqualTo(ReviewRequestReason.ALREADY_CURRENT));
        assertThat(readiness.pending(pinned, occasion, selected(), Map.of()))
                .extracting(PracticeFacts::id)
                .containsExactly(practice());
        versions.append(
                s.practice(), DefinitionTestFixtures.withCriteria(definition, "Show the expected result."), developer);
        assertThat(readiness.pending(pinned, occasion, selected(), current))
                .extracting(PracticeFacts::id)
                .containsExactly(practice());
    }

    @Test
    void shouldKeepOneOpenResultWhenAnAccountIsAbsorbed() {
        var unclaimed = accounts.saveAndFlush(Account.unclaimed("Roster developer"));
        jdbc.sql("INSERT INTO membership(workspace_id,account_id,role) VALUES(:ws,:account,'MEMBER')")
                .param("ws", ws)
                .param("account", unclaimed.getId())
                .update();
        var asUnclaimed = new Scenario(s.workspace(), unclaimed, s.practice(), s.item());
        var older = data.result(asUnclaimed, ResultOutcome.MET, now.minusSeconds(30));
        var newer = data.result(s, ResultOutcome.MET, now.minusSeconds(20));

        absorption.absorb(developer, Objects.requireNonNull(unclaimed.getId()));

        assertThat(endReason(older)).isEqualTo(ResultEndReason.OUTRANKED.name());
        assertThat(endReason(newer)).isEqualTo("OPEN");
    }

    /** A review of the work, ordered at {@code orderedAt}, claimed through the writer. */
    private Result claim(Instant orderedAt) {
        var pending = admissions.pending(s, orderedAt, developer, version(), ReviewOrigin.REQUEST);
        return writer.write(
                ws,
                pending.review(),
                admissions.candidate(pending, ResultOutcome.MET),
                Instant.now(),
                CapturedTextProbe.NONE,
                null);
    }

    /** As {@code ReuseCandidateQuery} asks: a result of any version with the current version's review digest. */
    private Optional<Result> reuse(UUID reviewId, @Nullable String itemVersion) {
        long current = Objects.requireNonNull(s.practice().getCurrentVersion().getId());
        return results.findReuseCandidate(
                ws,
                reviewId,
                practice(),
                reviewDigests.withSameDigest(ws, current),
                item(),
                Objects.requireNonNull(itemVersion),
                developer);
    }

    /** The stored end reason, or OPEN, read past the persistence context that a native update leaves stale. */
    private String endReason(Result result) {
        return jdbc.sql("SELECT coalesce(end_reason,'OPEN') FROM result WHERE id=:id")
                .param("id", result.getId())
                .query(String.class)
                .single();
    }

    /** The scenario's practice as a review selects it, read again so that it carries the current version. */
    private List<PracticeFacts> selected() {
        return List.of(Objects.requireNonNull(
                practiceQueries.inUseById(ws, Set.of(practice())).get(practice())));
    }

    private long practice() {
        return Objects.requireNonNull(s.practice().getId());
    }

    private long item() {
        return Objects.requireNonNull(s.item().getId());
    }

    private static String version() {
        return "version-" + UUID.randomUUID();
    }
}
