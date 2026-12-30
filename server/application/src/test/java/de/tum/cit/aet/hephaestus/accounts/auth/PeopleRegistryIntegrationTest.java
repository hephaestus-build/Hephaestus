package de.tum.cit.aet.hephaestus.accounts.auth;

import static de.tum.cit.aet.hephaestus.accounts.auth.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.HumanAccount;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipRoster;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

class PeopleRegistryIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private PeopleRegistryService people;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipRepository memberships;

    @Autowired
    private MembershipRoster roster;

    @Autowired
    private ResultRepository results;

    @Autowired
    private PracticeModelTestFixtures fixtures;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Test
    void shouldKeepOneAccountWhenConcurrentRosterWritesAndClaimsUseTheSameIdentity() throws Exception {
        var identity = identity(null);
        var start = new CountDownLatch(1);
        var rosterResults = new ArrayList<Future<Long>>();
        try (var executor = Executors.newFixedThreadPool(4)) {
            for (int i = 0; i < 4; i++)
                rosterResults.add(executor.submit(() -> {
                    start.await();
                    return people.ensureHuman(identity, "Roster developer").requireAccountId();
                }));
            start.countDown();
            long accountId = rosterResults.getFirst().get(30, TimeUnit.SECONDS);
            for (var result : rosterResults)
                assertThat(result.get(30, TimeUnit.SECONDS)).isEqualTo(accountId);
            var claim = executor.submit(() -> people.claim(identity));
            var roster = executor.submit(
                    () -> people.ensureHuman(identity, "Renamed developer").requireAccountId());
            assertThat(claim.get(30, TimeUnit.SECONDS)).isEqualTo(accountId);
            assertThat(roster.get(30, TimeUnit.SECONDS)).isEqualTo(accountId);
            assertThat(accounts.findById(accountId).orElseThrow().getStatus()).isEqualTo(Account.Status.ACTIVE);
            assertThat(identities.findByExactKey(identity.providerId(), identity.subject(), ""))
                    .hasSize(1);
        }
    }

    @Test
    void shouldKeepDisabledAuthorityWhenRosterSyncSeesAnIdentityAgain() {
        var identity = identity("team-1");
        long accountId = people.ensureHuman(identity, "Developer").requireAccountId();
        var row = identities.findByAccount_Id(accountId).getFirst();
        row.setDisabledAt(Instant.now());
        identities.saveAndFlush(row);
        assertThat(people.ensureHuman(identity, "Developer"))
                .isEqualTo(new HumanAccount.Refused(HumanAccount.Refusal.DISABLED, accountId));
        assertThat(identities.findByExactKey(identity.providerId(), identity.subject(), "team-1"))
                .hasSize(1);
        assertThat(accounts.findById(accountId).orElseThrow().getStatus()).isEqualTo(Account.Status.UNCLAIMED);
        assertThat(people.claim(identity)).isEqualTo(accountId);
        assertThat(identities
                        .findById(Objects.requireNonNull(row.getId()))
                        .orElseThrow()
                        .getDisabledAt())
                .isNull();
    }

    @Test
    void shouldMergeOverlappingMembershipsAndRetainLatestChoiceWhenAnUnclaimedAccountIsLinked() {
        var targetIdentity = identity(null);
        var sourceIdentity = gitLabIdentity();
        long targetId = people.ensureHuman(targetIdentity, "Claimed developer").requireAccountId();
        people.claim(targetIdentity);
        long sourceId = people.ensureHuman(sourceIdentity, "Roster developer").requireAccountId();
        var target = accounts.findById(targetId).orElseThrow();
        target.setAiChoice(AiChoice.CLOUD);
        target.setAiChoiceAt(Instant.parse("2026-01-01T00:00:00Z"));
        // The claimed developer answered Show; the roster account never answered, so it is hidden.
        target.setPublicActivityVisible(true);
        accounts.saveAndFlush(target);
        var source = accounts.findById(sourceId).orElseThrow();
        assertThat(source.isPublicActivityVisible()).isFalse();
        source.setAiChoice(AiChoice.NO_AI);
        source.setAiChoiceAt(Instant.parse("2026-02-01T00:00:00Z"));
        source.setAiChoiceWording("2026-12-23");
        source.setFeedbackDeliveryEnabled(false);
        accounts.saveAndFlush(source);
        var workspace = new Workspace();
        workspace.setWorkspaceSlug("people-" + UUID.randomUUID());
        workspace.setAccountType(AccountType.ORG);
        workspace.setDisplayName("People test");
        workspace.setAccountLogin("people");
        workspace = workspaces.saveAndFlush(workspace);
        var claimedMember =
                member(workspace, targetId, Membership.WorkspaceRole.MEMBER, Instant.parse("2026-02-01T00:00:00Z"));
        claimedMember.setLeftAt(Instant.parse("2026-03-01T00:00:00Z"));
        claimedMember.setOnboardingSeenRevision(9L);
        memberships.saveAndFlush(claimedMember);
        var rosterMember =
                member(workspace, sourceId, Membership.WorkspaceRole.ADMIN, Instant.parse("2026-01-01T00:00:00Z"));
        rosterMember.setHidden(true);
        rosterMember.setReviewSelected(true);
        rosterMember.setPublicActivitySeen(true);
        rosterMember.setGetStartedHidden(true);
        memberships.saveAndFlush(rosterMember);
        people.absorbUnclaimed(verifiedClaim(targetId, sourceId, sourceIdentity));
        assertThat(people.claim(sourceIdentity)).isEqualTo(targetId);
        var merged = memberships
                .findById(new Membership.Id(workspace.getId(), targetId))
                .orElseThrow();
        assertThat(merged.getRole()).isEqualTo(Membership.WorkspaceRole.ADMIN);
        assertThat(merged.isHidden()).isTrue();
        assertThat(merged.isReviewSelected()).isTrue();
        assertThat(merged.isPublicActivitySeen()).isTrue();
        assertThat(merged.isGetStartedHidden()).isTrue();
        assertThat(merged.getJoinedAt()).isEqualTo(rosterMember.getJoinedAt());
        assertThat(merged.getOnboardingSeenRevision()).isEqualTo(9L);
        assertThat(merged.getLeftAt()).isNull();
        assertThat(memberships.findById(new Membership.Id(workspace.getId(), sourceId)))
                .isEmpty();
        assertThat(accounts.findById(sourceId)).isEmpty();
        var mergedAccount = accounts.findById(targetId).orElseThrow();
        assertThat(mergedAccount.getAiChoice()).isEqualTo(AiChoice.NO_AI);
        assertThat(mergedAccount.getAiChoiceWording()).isEqualTo("2026-12-23");
        assertThat(jdbc.queryForList("""
                SELECT refs FROM privacy_journal
                WHERE kind = 'AI_CHOICE_NARROWED'
                  AND refs - 'identities' = jsonb_build_object('accountId', ?, 'choice', 'NO_AI',
                      'decidedAt', '2026-02-01T00:00:00Z', 'wording', '2026-12-23')
                  AND jsonb_array_length(refs->'identities') = 2
                """, targetId))
                .as("a restore repeats the choice for both identities of the claimed account")
                .hasSize(1);
        assertThat(mergedAccount.isFeedbackDeliveryEnabled()).isFalse();
        assertThat(mergedAccount.isPublicActivityVisible()).isTrue();
        assertThat(identities.findByAccount_Id(targetId)).hasSize(2);
        assertThat(people.ensureHuman(sourceIdentity, "Developer").requireAccountId())
                .isEqualTo(targetId);
    }

    /**
     * A claim of an unclaimed account takes that account's workspace rows before the two account rows, as a member sync
     * does: the sync holds a workspace and then waits for the accounts that it lists. So while the claim waits for a
     * workspace, it holds neither account row (#6803).
     */
    @Test
    void shouldHoldNoAccountRowWhileAClaimWaitsForAWorkspace() throws Exception {
        var targetIdentity = identity(null);
        var sourceIdentity = gitLabIdentity();
        long targetId = people.ensureHuman(targetIdentity, "Claimed developer").requireAccountId();
        people.claim(targetIdentity);
        long sourceId = people.ensureHuman(sourceIdentity, "Roster developer").requireAccountId();
        var workspace = new Workspace();
        workspace.setWorkspaceSlug("claim-order-" + UUID.randomUUID());
        workspace.setAccountType(AccountType.ORG);
        workspace.setDisplayName("Claim order test");
        workspace.setAccountLogin("claim-order");
        long workspaceId =
                Objects.requireNonNull(workspaces.saveAndFlush(workspace).getId());
        memberships.saveAndFlush(
                member(workspace, sourceId, Membership.WorkspaceRole.MEMBER, Instant.parse("2026-01-01T00:00:00Z")));
        var template = new TransactionTemplate(transactions);
        var holding = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var holderBackend = new AtomicInteger();
        var claimBackend = new AtomicInteger();
        try (var executor = Executors.newFixedThreadPool(2)) {
            Future<?> holder = executor.submit(() -> template.executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT id FROM workspace WHERE id = ? FOR NO KEY UPDATE", Long.class, workspaceId);
                holderBackend.set(backend());
                holding.countDown();
                await(release);
            }));
            try {
                assertThat(holding.await(30, TimeUnit.SECONDS)).isTrue();
                Future<?> claim = executor.submit(() -> template.executeWithoutResult(status -> {
                    claimBackend.set(backend());
                    people.absorbUnclaimed(verifiedClaim(targetId, sourceId, sourceIdentity));
                }));
                awaitBlockedBy(claimBackend, holderBackend.get(), claim);
                assertThat(jdbc.queryForList(
                                "SELECT id FROM account WHERE id IN (?, ?) FOR NO KEY UPDATE NOWAIT",
                                Long.class,
                                targetId,
                                sourceId))
                        .as("the waiting claim holds neither account row")
                        .hasSize(2);
                release.countDown();
                holder.get(30, TimeUnit.SECONDS);
                claim.get(30, TimeUnit.SECONDS);
            } finally {
                release.countDown();
            }
        }
        assertThat(accounts.findById(sourceId)).isEmpty();
        assertThat(memberships.findById(new Membership.Id(workspaceId, targetId)))
                .isPresent();
    }

    @Test
    void shouldPreserveDeliveredReceiptsAndReplaceTheOlderResultWhenUnclaimedAttributionIsAbsorbed() {
        var targetIdentity = identity(null);
        long targetId = people.ensureHuman(targetIdentity, "Claimed developer").requireAccountId();
        people.claim(targetIdentity);
        var sourceIdentity = gitLabIdentity();
        long sourceId = people.ensureHuman(sourceIdentity, "Roster developer").requireAccountId();
        var workspace = new Workspace();
        workspace.setWorkspaceSlug("claim-merge-" + UUID.randomUUID());
        workspace.setAccountType(AccountType.ORG);
        workspace.setDisplayName("Claim merge");
        workspace.setAccountLogin("claim-merge-" + UUID.randomUUID());
        workspace = workspaces.saveAndFlush(workspace);
        var work =
                fixtures.work(workspace, "merge-" + UUID.randomUUID().toString().substring(0, 8), "chat.thread", 1L);
        var older = fixtures.result(work, targetId, "Older result");
        var newer = fixtures.result(fixtures.forkReview(work), sourceId, "Newer result");
        // The review of the newer result also judged the other account of the same person, in the same moment.
        var twin = new UUID(0, newer.getId().getLeastSignificantBits());
        jdbc.update("""
                INSERT INTO result SELECT (jsonb_populate_record(r, jsonb_build_object('id',?::text,'about_account_id',?))).*
                FROM result r WHERE id=?
                """, twin.toString(), targetId, newer.getId());
        var feedback =
                fixtures.feedback(newer, FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, "Confirmed copy words");
        UUID copyId = FeedbackIds.copy(feedback.getId(), FeedbackCopyKind.SUMMARY, 0);
        String marker = FeedbackTestMarkers.copyMarker(copyId);
        PostgreSQLTestContainer.ownerJdbc()
                .update("""
                WITH sample (id,workspace_id,feedback_id,kind,position,state,write_started_at,write_key,write_marker,external_ref,created_at,posted_at) AS (
                 VALUES (CAST(? AS uuid),?,CAST(? AS uuid),'SUMMARY',0,'POSTED',CURRENT_TIMESTAMP,?,?,'retained-copy',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,created_at)
                 SELECT id,workspace_id,feedback_id,kind,position,created_at FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_started_at,write_key,write_marker,external_ref,posted_at)
                SELECT id,workspace_id,feedback_id,'PRESENT','PRESENT',
                       state,write_started_at,write_key,write_marker,external_ref,posted_at FROM sample JOIN stored USING(id)
                """, copyId, workspace.getId(), feedback.getId(), copyId.toString(), marker);
        jdbc.update("""
            INSERT INTO work_copy_generation(workspace_id, account_id, copy_lane, last_generation)
            VALUES (?, ?, 'source-lane', 12), (?, ?, 'target-lane', 4)
            """, workspace.getId(), sourceId, workspace.getId(), targetId);

        people.absorbUnclaimed(verifiedClaim(targetId, sourceId, sourceIdentity));

        assertThat(people.claim(sourceIdentity)).isEqualTo(targetId);
        assertThat(jdbc.queryForList("""
            SELECT last_generation FROM work_copy_generation
            WHERE workspace_id = ? AND account_id = ? ORDER BY copy_lane
            """, Integer.class, workspace.getId(), targetId))
                .containsExactly(12, 4);
        assertThat(jdbc.queryForObject("SELECT about_account_id FROM result WHERE id=?", Long.class, newer.getId()))
                .isEqualTo(targetId);
        assertThat(results.findReplacedIds(
                        Objects.requireNonNull(workspace.getId()), new UUID[] {older.getId(), twin, newer.getId()}))
                .as("both results of the review stay, and one of them holds")
                .containsExactlyInAnyOrder(older.getId(), twin);
        assertThat(jdbc.queryForObject(
                        "SELECT person_account_id FROM feedback WHERE id=?", Long.class, feedback.getId()))
                .isEqualTo(targetId);
        assertThat(jdbc.queryForObject("SELECT body FROM feedback WHERE id=?", String.class, feedback.getId()))
                .isEqualTo("Confirmed copy words");
        assertThat(jdbc.queryForObject("SELECT state FROM feedback WHERE id=?", String.class, feedback.getId()))
                .isEqualTo("DELIVERED");
        assertThat(jdbc.queryForObject(
                        "SELECT person_account_id FROM text_source WHERE feedback_id=?", Long.class, feedback.getId()))
                .isEqualTo(targetId);
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT external_ref FROM comment_placement WHERE copy_id=?", String.class, copyId))
                .isEqualTo("retained-copy");
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT write_marker FROM comment_placement WHERE copy_id=?", String.class, copyId))
                .isEqualTo(marker);
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject("SELECT state FROM comment_placement WHERE copy_id=?", String.class, copyId))
                .isEqualTo("POSTED");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM feedback_copy WHERE feedback_id=?", Long.class, feedback.getId()))
                .isEqualTo(1L);
        assertThat(memberships.findById(new Membership.Id(workspace.getId(), sourceId)))
                .isEmpty();
        assertThat(accounts.findById(sourceId)).isEmpty();
    }

    @Test
    void shouldKeepOneOwnerWhenTwoVerifiedLinksRaceToAbsorbTheSameUnclaimedAccount() throws Exception {
        var firstIdentity = identity(null);
        var secondIdentity = identity(null);
        var sourceIdentity = gitLabIdentity();
        long firstId =
                people.ensureHuman(firstIdentity, "First claimed developer").requireAccountId();
        long secondId =
                people.ensureHuman(secondIdentity, "Second claimed developer").requireAccountId();
        people.claim(firstIdentity);
        people.claim(secondIdentity);
        long sourceId = people.ensureHuman(sourceIdentity, "Roster developer").requireAccountId();
        var start = new CountDownLatch(1);
        var attempts = new ArrayList<Future<Long>>();
        var successful = new ArrayList<Long>();
        try (var executor = Executors.newFixedThreadPool(2)) {
            for (long targetId : new long[] {firstId, secondId}) {
                attempts.add(executor.submit(() -> {
                    start.await();
                    people.absorbUnclaimed(verifiedClaim(targetId, sourceId, sourceIdentity));
                    return targetId;
                }));
            }
            start.countDown();
            int conflicts = 0;
            for (var attempt : attempts) {
                try {
                    successful.add(attempt.get(30, TimeUnit.SECONDS));
                } catch (ExecutionException failure) {
                    assertThat(failure.getCause()).isInstanceOf(ResponseStatusException.class);
                    conflicts++;
                }
            }
            assertThat(successful).hasSize(1);
            assertThat(conflicts).isEqualTo(1);
        }
        assertThat(accounts.findById(sourceId)).isEmpty();
        var owners = identities.findByExactKey(sourceIdentity.providerId(), sourceIdentity.subject(), "");
        assertThat(owners).hasSize(1);
        assertThat(owners.getFirst().getAccount().getId()).isEqualTo(successful.getFirst());
        assertThat(accounts.findById(firstId)).isPresent();
        assertThat(accounts.findById(secondId)).isPresent();
    }

    @Test
    void shouldRejectAbsorptionWhenBothAccountsAreClaimed() {
        var first = identity(null);
        var second = identity(null);
        long firstId = people.ensureHuman(first, "First").requireAccountId();
        long secondId = people.ensureHuman(second, "Second").requireAccountId();
        people.claim(first);
        people.claim(second);
        assertThatThrownBy(() -> people.absorbUnclaimed(verifiedClaim(firstId, secondId, second)))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(identities.findByAccount_Id(firstId)).hasSize(1);
        assertThat(identities.findByAccount_Id(secondId)).hasSize(1);
    }

    @Test
    void shouldPreserveLeftMembershipControlsWhenAConnectedSourceSeesTheHumanAgain() {
        var identity = identity(null);
        long accountId = people.ensureHuman(identity, "Former member").requireAccountId();
        var workspace = new Workspace();
        workspace.setWorkspaceSlug("left-" + UUID.randomUUID());
        workspace.setAccountType(AccountType.ORG);
        workspace.setDisplayName("Left membership");
        workspace.setAccountLogin("left-" + UUID.randomUUID());
        workspace = workspaces.saveAndFlush(workspace);
        var former =
                member(workspace, accountId, Membership.WorkspaceRole.ADMIN, Instant.parse("2026-01-01T00:00:00Z"));
        former.setHidden(true);
        former.setReviewSelected(true);
        former.setLeftAt(Instant.parse("2026-02-01T00:00:00Z"));
        memberships.saveAndFlush(former);
        assertThat(roster.admitMembers(workspace.getId(), Map.of(identity, "Former member")))
                .isEmpty();
        var retained = memberships
                .findById(new Membership.Id(workspace.getId(), accountId))
                .orElseThrow();
        assertThat(retained.getLeftAt()).isEqualTo(former.getLeftAt());
        assertThat(retained.getRole()).isEqualTo(Membership.WorkspaceRole.ADMIN);
        assertThat(retained.isHidden()).isTrue();
        assertThat(retained.isReviewSelected()).isTrue();
    }

    private PersonIdentity gitLabIdentity() {
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITLAB, "https://gitlab.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.com")));
        return new PersonIdentity(
                Objects.requireNonNull(provider.getId()), UUID.randomUUID().toString(), null);
    }

    @Test
    void shouldRefuseAnErasedIdentityAsAnOutcomeWithoutSpoilingTheCallersTransaction() {
        var erased = identity(null);
        long erasedAccountId = people.ensureHuman(erased, "Erased developer").requireAccountId();
        jdbc.update(
                "INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES (?,?,?,'','ERASED')",
                UUID.randomUUID(),
                erased.providerId(),
                erased.subject());
        var other = identity(null);

        // One roster pass that meets the erased person first and another person after them.
        List<HumanAccount> outcomes = Objects.requireNonNull(new TransactionTemplate(transactions)
                .execute(status -> List.of(
                        people.ensureHuman(erased, "Erased developer"), people.ensureHuman(other, "Other developer"))));

        assertThat(outcomes.getFirst())
                .isEqualTo(new HumanAccount.Refused(HumanAccount.Refusal.ERASED, erasedAccountId));
        long otherAccountId = outcomes.get(1).requireAccountId();
        assertThat(accounts.findById(otherAccountId))
                .as("the pass committed: the refusal did not mark it rollback-only")
                .isPresent();
    }

    @Test
    void shouldRefuseAnIdentityWhoseAccountIsBeingErasedAsAnOutcome() {
        var identity = identity(null);
        long accountId = people.ensureHuman(identity, "Developer").requireAccountId();
        var account = accounts.findById(accountId).orElseThrow();
        AccountFixtures.moveTo(account, Account.Status.DELETING);
        accounts.saveAndFlush(account);

        assertThat(people.ensureHuman(identity, "Developer"))
                .isEqualTo(new HumanAccount.Refused(HumanAccount.Refusal.OWNER_ERASED, accountId));
        assertThat(identities.findByExactKey(identity.providerId(), identity.subject(), ""))
                .hasSize(1);
    }

    @Test
    void shouldFindTheOwningAccountWithoutCreatingOne() {
        var identity = identity(null);

        assertThat(people.findHuman(identity)).isEmpty();
        assertThat(identities.findByExactKey(identity.providerId(), identity.subject(), ""))
                .isEmpty();

        long accountId = people.ensureHuman(identity, "Developer").requireAccountId();
        assertThat(people.findHuman(identity)).contains(accountId);
    }

    /** A provider's removal of a disabled identity still reaches its owner, so the removal ends their grant. */
    @Test
    void shouldFindTheOwnerOfADisabledIdentity() {
        var identity = identity(null);
        long accountId = people.ensureHuman(identity, "Developer").requireAccountId();
        var row = identities.findByAccount_Id(accountId).getFirst();
        row.setDisabledAt(Instant.now());
        identities.saveAndFlush(row);

        assertThat(people.findHuman(identity)).contains(accountId);
    }

    private PersonIdentity identity(@Nullable String team) {
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> providers.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        return new PersonIdentity(
                Objects.requireNonNull(provider.getId()), UUID.randomUUID().toString(), team);
    }

    private static Membership member(
            Workspace workspace, long accountId, Membership.WorkspaceRole role, Instant joined) {
        var member = new Membership();
        member.setWorkspace(workspace);
        member.setId(new Membership.Id(workspace.getId(), accountId));
        member.setRole(role);
        member.setJoinedAt(joined);
        return member;
    }

    private int backend() {
        return Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
    }

    /** Waits until the session that {@code waiter} names waits for the session {@code blocker}. */
    private void awaitBlockedBy(AtomicInteger waiter, int blocker, Future<?> contender) throws InterruptedException {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(30));
        while (Instant.now().isBefore(deadline)) {
            assertThat(contender.isDone())
                    .as("the contender must wait for the lock")
                    .isFalse();
            if (waiter.get() != 0
                    && Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT ? = ANY(pg_blocking_pids(?))", Boolean.class, blocker, waiter.get()))) return;
            Thread.sleep(20); // NOPMD - poll interval of a bounded wait
        }
        throw new AssertionError("The contender never waited for the expected session");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(30, TimeUnit.SECONDS)) throw new AssertionError("The test never released the holder");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
