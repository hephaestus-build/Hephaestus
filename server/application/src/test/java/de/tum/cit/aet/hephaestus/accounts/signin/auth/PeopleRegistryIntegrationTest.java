package de.tum.cit.aet.hephaestus.accounts.signin.auth;

import static de.tum.cit.aet.hephaestus.accounts.signin.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.account.spi.HumanAccount;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.People;
import de.tum.cit.aet.hephaestus.mentoring.privacy.adapter.PersonalMessageData;
import de.tum.cit.aet.hephaestus.mentoring.sessions.PersonalMessagePlaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MembershipRoster;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PracticeModelTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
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
import tools.jackson.databind.ObjectMapper;

class PeopleRegistryIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private VerifiedAccountAbsorption absorption;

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
    private CheckRepository checks;

    @Autowired
    private PracticeModelTestFixtures fixtures;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    @Test
    void shouldKeepOneAccountWhenConcurrentRosterWritesAndClaimsUseTheSameIdentity() throws Exception {
        var identity = identity(null);
        var start = new CountDownLatch(1);
        var rosterChecks = new ArrayList<Future<Long>>();
        try (var executor = Executors.newFixedThreadPool(4)) {
            for (int i = 0; i < 4; i++)
                rosterChecks.add(executor.submit(OrganizationJobs.captureCall(() -> {
                    start.await();
                    return people.ensureHuman(identity, "Roster developer").requireAccountId();
                })));
            start.countDown();
            long accountId = rosterChecks.getFirst().get(30, TimeUnit.SECONDS);
            for (var check : rosterChecks)
                assertThat(check.get(30, TimeUnit.SECONDS)).isEqualTo(accountId);
            var claim = executor.submit(OrganizationJobs.captureCall(() -> people.claim(identity)));
            var roster = executor.submit(OrganizationJobs.captureCall(
                    () -> people.ensureHuman(identity, "Renamed developer").requireAccountId()));
            assertThat(claim.get(30, TimeUnit.SECONDS)).isEqualTo(accountId);
            assertThat(roster.get(30, TimeUnit.SECONDS)).isEqualTo(accountId);
            assertThat(accounts.findById(accountId).orElseThrow().getStatus()).isEqualTo(Account.Status.ACTIVE);
            assertThat(identities.findByExactKey(identity.serverId(), identity.subject(), ""))
                    .hasSize(1);
        }
    }

    @Test
    void shouldFindTheSameHolderAloneAndAmongManySubjects(@Autowired AccountIdentityQuery links) {
        var identity = identity("team-1");
        long server = identity.serverId();
        long former = link(identity, "team-1", true);
        long holder = link(identity, "team-1", false);
        long elsewhere = link(identity, "team-2", false);
        assertThat(former).isNotEqualTo(holder);

        assertThat(links.resolveHolderAccountIds(server, List.of(identity.subject(), "nobody"), "team-1"))
                .isEqualTo(Map.of(identity.subject(), holder));
        assertThat(links.resolveHolderAccountId(server, identity.subject(), "team-1"))
                .contains(holder);
        assertThat(links.resolveHolderAccountId(server, identity.subject(), "team-2"))
                .contains(elsewhere);
        assertThat(links.resolveHolderAccountId(server, "nobody", "team-1")).isEmpty();
    }

    /** Links the identity to a new account, and returns that account. */
    private long link(PersonIdentity identity, String team, boolean ended) {
        long account = Objects.requireNonNull(
                jdbc.queryForObject("INSERT INTO account(display_name) VALUES ('Developer') RETURNING id", Long.class));
        jdbc.update("""
                INSERT INTO identity(account_id,server_id,provider_user_key,provider_team_id,linked_at,linked_via,disabled_at)
                VALUES (?,?,?,?,now(),'MANUAL',CASE WHEN ? THEN now() END)
                """, account, identity.serverId(), identity.subject(), team, ended);
        return account;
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
        assertThat(identities.findByExactKey(identity.serverId(), identity.subject(), "team-1"))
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
        accounts.saveAndFlush(target);
        var source = accounts.findById(sourceId).orElseThrow();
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
        memberships.saveAndFlush(rosterMember);
        absorption.absorbUnclaimed(verifiedClaim(targetId, sourceId, sourceIdentity));
        assertThat(people.claim(sourceIdentity)).isEqualTo(targetId);
        var merged = memberships
                .findById(new Membership.Id(workspace.getId(), targetId))
                .orElseThrow();
        assertThat(merged.getRole()).isEqualTo(Membership.WorkspaceRole.ADMIN);
        assertThat(merged.isHidden()).isTrue();
        assertThat(merged.isReviewSelected()).isTrue();
        assertThat(merged.getJoinedAt()).isEqualTo(rosterMember.getJoinedAt());
        assertThat(merged.getOnboardingSeenRevision()).isEqualTo(9L);
        assertThat(merged.getLeftAt()).isNull();
        assertThat(memberships.findById(new Membership.Id(workspace.getId(), sourceId)))
                .isEmpty();
        assertThat(accounts.findById(sourceId)).isEmpty();
        var mergedAccount = accounts.findById(targetId).orElseThrow();
        assertThat(mergedAccount.getAiChoice()).isEqualTo(AiChoice.NO_AI);
        assertThat(mergedAccount.getAiChoiceWording()).isEqualTo("2026-12-23");
        var choices = fixtureSql.read(rows -> rows.queryForList("""
            SELECT refs FROM privacy_journal
            WHERE kind = 'AI_CHOICE_NARROWED'
              AND refs - 'identities' = jsonb_build_object('accountId', ?, 'choice', 'NO_AI',
                  'decidedAt', '2026-02-01T00:00:00Z', 'wording', '2026-12-23')
              AND jsonb_array_length(refs->'identities') = 2
            """, targetId));
        assertThat(choices)
                .as("a restore repeats the choice for both identities of the claimed account")
                .hasSize(1);
        assertThat(mergedAccount.isFeedbackDeliveryEnabled()).isFalse();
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
            Future<?> holder = executor.submit(OrganizationJobs.capture(() -> template.executeWithoutResult(status -> {
                jdbc.queryForObject("SELECT id FROM workspace WHERE id = ? FOR NO KEY UPDATE", Long.class, workspaceId);
                holderBackend.set(backend());
                holding.countDown();
                await(release);
            })));
            try {
                assertThat(holding.await(30, TimeUnit.SECONDS)).isTrue();
                Future<?> claim =
                        executor.submit(OrganizationJobs.capture(() -> template.executeWithoutResult(status -> {
                            claimBackend.set(backend());
                            absorption.absorbUnclaimed(verifiedClaim(targetId, sourceId, sourceIdentity));
                        })));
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
    void shouldPreserveTheReceiptAndReplaceTheOlderCheckWhenAnAccountIsClaimed(
            @Autowired ItemPlans plans, @Autowired ItemSends sends, @Autowired FindingRepository findings) {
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
                fixtures.work(workspace, "merge-" + UUID.randomUUID().toString().substring(0, 8), "slack.thread", 1L);
        var older = fixtures.check(work, targetId, "Older check");
        var newer = fixtures.checkWithProblem(
                fixtures.forkReview(work), sourceId, "Newer check", "The example is missing.");
        // The review of the newer check also judged the other account of the same person, in the same moment.
        var twin = new UUID(0, newer.getId().getLeastSignificantBits());
        jdbc.update("""
                INSERT INTO review_check SELECT (jsonb_populate_record(r, jsonb_build_object('id',?::text,'about_account_id',?, 'outcome','MET'))).*
                FROM review_check r WHERE id=?
                """, twin.toString(), targetId, newer.getId());
        var finding = findings.findSeen(newer.getWorkspaceId(), List.of(newer.getId()))
                .getFirst();
        ReviewIntegrationData.comment(
                fixtureSql,
                plans,
                sends,
                newer.getWorkspaceId(),
                newer.getItemId(),
                newer.getReviewId(),
                Objects.requireNonNull(newer.getRevision()),
                People.toolAccount(sourceId),
                finding.requireProblemId(),
                finding.getId(),
                "retained-copy");
        absorption.absorbUnclaimed(verifiedClaim(targetId, sourceId, sourceIdentity));

        assertThat(people.claim(sourceIdentity)).isEqualTo(targetId);

        assertThat(jdbc.queryForObject(
                        "SELECT about_account_id FROM review_check WHERE id=?", Long.class, newer.getId()))
                .isEqualTo(targetId);
        assertThat(checks.findReplacedIds(
                        Objects.requireNonNull(workspace.getId()), new UUID[] {older.getId(), twin, newer.getId()}))
                .as("both checks of the review stay, and one of them holds")
                .containsExactlyInAnyOrder(older.getId(), twin);
        assertThat(plans.delivered(newer.getWorkspaceId(), targetId))
                .singleElement()
                .satisfies(delivery -> {
                    assertThat(delivery.receipt()).isEqualTo("retained-copy");
                    assertThat(delivery.findingVersion()).isEqualTo(finding.getId());
                    assertThat(delivery.key().person()).isEqualTo(People.person(targetId));
                });
        assertThat(plans.delivered(newer.getWorkspaceId(), sourceId)).isEmpty();
        assertThat(memberships.findById(new Membership.Id(workspace.getId(), sourceId)))
                .isEmpty();
        assertThat(accounts.findById(sourceId)).isEmpty();
    }

    @Test
    void shouldGiveTheDirectMessagesOfBothAccountsToTheirPersonAlone(
            @Autowired PersonalMessagePlaces places,
            @Autowired PersonalMessageData messages,
            @Autowired OwnerScope owners,
            @Autowired ObjectMapper mapper) {
        var targetIdentity = identity(null);
        long targetId = people.ensureHuman(targetIdentity, "Claimed developer").requireAccountId();
        people.claim(targetIdentity);
        var sourceIdentity = gitLabIdentity();
        long sourceId = people.ensureHuman(sourceIdentity, "Roster developer").requireAccountId();
        long strangerId =
                people.ensureHuman(identity(null), "Another developer").requireAccountId();
        var workspace = new Workspace();
        workspace.setWorkspaceSlug("claim-messages-" + UUID.randomUUID());
        workspace.setAccountType(AccountType.ORG);
        workspace.setDisplayName("Claim messages");
        workspace.setAccountLogin("claim-messages-" + UUID.randomUUID());
        long ws = Objects.requireNonNull(workspaces.saveAndFlush(workspace).getId());
        long connection = WorkFixtures.active(ws, new ItemKind("slack.thread"));
        var own = answered(ws, connection, targetId);
        var joined = answered(ws, connection, sourceId);
        var foreign = answered(ws, connection, strangerId);

        absorption.absorbUnclaimed(verifiedClaim(targetId, sourceId, sourceIdentity));

        assertThat(places.find(ws, targetId, own)).isPresent();
        assertThat(places.find(ws, targetId, joined)).isPresent();
        assertThat(places.find(ws, targetId, foreign)).isEmpty();
        assertThat(places.find(ws, strangerId, own)).isEmpty();
        assertThat(places.find(ws, strangerId, joined)).isEmpty();
        assertThat(places.find(ws, sourceId, joined)).isEmpty();
        var template = new TransactionTemplate(transactions);
        template.executeWithoutResult(status -> {
            owners.ofJob(targetId);
            assertThat(messages.sections(targetId, mapper).getFirst().value())
                    .as("the export has both messages")
                    .hasSize(2);
            assertThat(messages.forAccount(targetId).replies())
                    .as("an erasure takes both answers out of Slack")
                    .hasSize(2);
            messages.eraseAccount(targetId);
        });
        WorkspaceTestFixtures.inWorkspace(jdbc, ws, rows -> {
            assertThat(rows.queryForList("SELECT id FROM personal_message_place WHERE workspace_id=?", UUID.class, ws))
                    .containsExactly(foreign);
            assertThat(rows.queryForList(
                            "SELECT place_id FROM personal_message_delivery WHERE workspace_id=?", UUID.class, ws))
                    .containsExactly(foreign);
        });
    }

    /** A direct message of this account in Slack, with the answer that Slack confirmed. */
    private UUID answered(long workspace, long connection, long account) {
        var place = UUID.randomUUID();
        String channel = "D" + account;
        WorkspaceTestFixtures.inWorkspace(jdbc, workspace, rows -> {
            rows.update("""
                    INSERT INTO personal_message_place
                        (id,workspace_id,account_id,connection_id,channel,sender,native_id,revision)
                    VALUES (?,?,?,?,?,?,'1790000000.000001','1790000000.000001')
                    """, place, workspace, account, connection, channel, "U" + account);
            rows.update("""
                    INSERT INTO personal_message_delivery
                        (place_id,workspace_id,account_id,connection_id,channel,message_id,delivery_key,state,native_id,updated_at)
                    VALUES (?,?,?,?,?,?,'send','confirmed','1790000000.000002',now())
                    """, place, workspace, account, connection, channel, UUID.randomUUID());
        });
        return place;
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
                attempts.add(executor.submit(OrganizationJobs.captureCall(() -> {
                    start.await();
                    absorption.absorbUnclaimed(verifiedClaim(targetId, sourceId, sourceIdentity));
                    return targetId;
                })));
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
        var owners = identities.findByExactKey(sourceIdentity.serverId(), sourceIdentity.subject(), "");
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
        assertThatThrownBy(() -> absorption.absorbUnclaimed(verifiedClaim(firstId, secondId, second)))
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
                "INSERT INTO identity_restriction(id,server_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES (?,?,?,'','ERASED')",
                UUID.randomUUID(),
                erased.serverId(),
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
        assertThat(identities.findByExactKey(identity.serverId(), identity.subject(), ""))
                .hasSize(1);
    }

    @Test
    void shouldFindTheOwningAccountWithoutCreatingOne() {
        var identity = identity(null);

        assertThat(people.findHuman(identity)).isEmpty();
        assertThat(identities.findByExactKey(identity.serverId(), identity.subject(), ""))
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
