package de.tum.cit.aet.hephaestus.reviews.runs;

import static de.tum.cit.aet.hephaestus.accounts.signin.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.RowSweepAdmission;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedEvidence;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.privacy.adapter.CheckAccountAbsorptionContributor;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckAdmission;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.CapturedTextProbe;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;

/** Which check of a practice, work and person holds, and what a later review does with it. */
@Transactional("fixtureTransactionManager")
class CurrentResultIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    ReviewAdmissionData admissions;

    @Autowired
    OwnerScope owners;

    @Autowired
    CheckAdmission writer;

    @Autowired
    CheckRepository checks;

    @Autowired
    CheckAccountAbsorptionContributor absorption;

    @Autowired
    RowSweepAdmission admission;

    @Autowired
    AccountRepository accounts;

    @Autowired
    ReviewReadinessEdge readiness;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    ReviewPracticeQueries practiceQueries;

    @Autowired
    @FixtureSql.Rows
    JdbcClient jdbc;

    Scenario s;
    long ws;
    long developer;
    Instant now;

    @BeforeEach
    void setUp() {
        s = data.scenario();
        ws = Objects.requireNonNull(s.workspace().getId());
        owners.keepWorkspaceJob(ws);
        developer = Objects.requireNonNull(s.account().getId());
        now = Instant.now();
    }

    @Test
    void shouldReplaceAnEarlierResultAndOneOfAnOlderReviewThatComesLate() {
        var first = admitted(now.minusSeconds(40));
        var newer = admitted(now.minusSeconds(30));
        var late = admitted(now.minusSeconds(60));

        assertThat(replaced(first, newer, late)).containsExactlyInAnyOrder(first.getId(), late.getId());
    }

    @Test
    void shouldSkipOnlyThePracticeWhoseReviewDigestAndWorkAreCurrent() {
        var earlier = data.check(s, CheckOutcome.MET, now.minusSeconds(20));
        var pinned = ItemFixtures.snapshot(new ItemRef(ws, item(), s.item().getKind(), null), Map.of())
                .version(new ItemVersion(version(), null))
                .build();
        var occasion = Set.of(new ItemEventName("github.pull_request.closed"));
        var current = Map.of(earlier.getId(), Currentness.CURRENT);
        var definition = versions.definitionOf(s.practice().getCurrentVersion());
        versions.append(s.practice(), DefinitionTestFixtures.withCommentAtPlace(definition, false), developer);

        assertThatThrownBy(() -> readiness.pending(pinned, occasion, selected(), current))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        rejection ->
                                assertThat(rejection.eventReason()).isEqualTo(ReviewRequestReason.ALREADY_CURRENT));
        assertThat(readiness.pending(pinned, occasion, selected(), Map.of()))
                .extracting(PracticeFacts::id)
                .containsExactly(practice());
        versions.append(
                s.practice(), DefinitionTestFixtures.withCriteria(definition, "Show the expected check."), developer);
        assertThat(readiness.pending(pinned, occasion, selected(), current))
                .extracting(PracticeFacts::id)
                .containsExactly(practice());
    }

    @Test
    void shouldLetOneResultHoldWhenAnAccountIsAbsorbed() {
        var unclaimed = accounts.saveAndFlush(Account.unclaimed("Roster developer"));
        jdbc.sql("INSERT INTO membership(workspace_id,account_id,role) VALUES(:ws,:account,'MEMBER')")
                .param("ws", ws)
                .param("account", unclaimed.getId())
                .update();
        var asUnclaimed = new Scenario(s.workspace(), unclaimed, s.practice(), s.item());
        var older = data.check(asUnclaimed, CheckOutcome.MET, now.minusSeconds(30));
        var newer = data.check(s, CheckOutcome.MET, now.minusSeconds(20));

        admission.admitAccountAbsorption(verifiedClaim(
                developer, Objects.requireNonNull(unclaimed.getId()), new PersonIdentity(1, "roster-developer", null)));
        absorption.absorb(developer, Objects.requireNonNull(unclaimed.getId()));

        assertThat(replaced(older, newer)).containsExactly(older.getId());
    }

    /** The check of a review of the work that was ordered at {@code orderedAt}, through its admission. */
    private ReviewCheck admitted(Instant orderedAt) {
        var pending = admissions.pending(s, orderedAt, developer, version(), ReviewOrigin.REQUEST);
        return writer.admit(
                        ws,
                        pending.review(),
                        new CheckAdmission.Closed(
                                admissions.candidate(pending, CheckOutcome.MET),
                                null,
                                null,
                                null,
                                null,
                                null,
                                CapturedTextProbe.NONE,
                                PinnedEvidence.Reads.empty()),
                        Instant.now())
                .check();
    }

    /** The ones among the checks that a newer one replaced. */
    private List<UUID> replaced(ReviewCheck... among) {
        return checks.findReplacedIds(
                ws, Stream.of(among).map(ReviewCheck::getId).toArray(UUID[]::new));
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
