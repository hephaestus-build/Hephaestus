package de.tum.cit.aet.hephaestus.context.integrations.slack.actions.interactivity;

import static de.tum.cit.aet.hephaestus.accounts.signin.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.VerifiedAccountAbsorption;
import de.tum.cit.aet.hephaestus.context.actions.outbox.AgentActions;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.evidence.ConversationFeedbackErasure;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.events.SlackParticipantConsentService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.SlackEventFixture;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.messaging.SlackInteractiveReplyAdapter;
import de.tum.cit.aet.hephaestus.context.integrations.slack.actions.onboarding.SlackAppHomeService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.identity.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelEvents;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackLooks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackPersonErasureService;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.testconfig.StoredCheckFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class SlackAppHomeOptOutErasureIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ApplicationContext context;

    @Autowired
    private VerifiedAccountAbsorption verifiedClaims;

    private static final String TEAM = "T1";
    private static final String CHANNEL = "C1";
    private static final String OPTING_OUT_SLACK_USER = "UME";

    @Autowired
    private StoredEvents storedEvents;

    @Autowired
    private ProviderEventStore eventStore;

    @Autowired
    private Removals removals;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private SlackMessageRepository messageRepository;

    @Autowired
    private SlackThreadRepository threadRepository;

    @Autowired
    private SlackParticipantConsentRepository participantConsentRepository;

    private SlackMessageRepository messageRepositoryRows;
    private SlackThreadRepository threadRepositoryRows;
    private SlackParticipantConsentRepository participantConsentRepositoryRows;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void repositories(
            FixtureSql fixtures,
            SlackMessageRepository messageRepository,
            SlackThreadRepository threadRepository,
            SlackParticipantConsentRepository participantConsentRepository) {
        messageRepositoryRows = fixtures.asWorkspaceCaller(messageRepository);
        threadRepositoryRows = fixtures.asWorkspaceCaller(threadRepository);
        participantConsentRepositoryRows = fixtures.asWorkspaceCaller(participantConsentRepository);
    }

    @Autowired
    private ConversationFeedbackErasure conversationFeedbackErasure;

    @Autowired
    private ConversationContextLocks contextFence;

    @Autowired
    private FeedbackResponseRepository responses;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private IdentityProviderRepository identityProviderRepository;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbcTemplate;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private PrivacyJournal journal;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private ApplicationEventPublisher events;

    @Autowired
    private FailedEventPublications failedPublications;

    @Autowired
    private PeopleRegistryService people;

    @Autowired
    private AccountIdentityQuery accountIdentities;

    @Autowired
    private AccountMembershipQuery accountMemberships;

    @Autowired
    private AccountSummaryQuery accountSummaries;

    @Autowired
    private List<TextErasure.Store> texts;

    private final JsonMapper mapper = JsonMapper.builder().build();

    private SlackInteractivityHandler handler;
    private SlackConversationIdentityResolver identityResolver;
    private GitProviderRegistry providers;
    private long slackServerId;

    @Autowired
    private ConnectionRepository connections;

    private long workspaceId;
    private long connectionId;
    private long meMemberId;
    private long otherMemberId;
    private StoredCheckFixtures checks;
    private IdentityProvider github;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        IdentityProvider provider = identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> identityProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        slackServerId = Objects.requireNonNull(identityProviderRepository
                .saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com"))
                .getId());
        Workspace workspace = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("slack-optout-erase"));
        workspaceId = workspace.getId();
        connectionId = SlackThreadTestSupport.connect(connections, workspaceId, TEAM)
                .ref()
                .connectionId();
        new SlackThreadTestSupport(fixtureRows, connectionId).seedChannel(workspaceId, TEAM, CHANNEL, "ACTIVE");
        meMemberId =
                SlackThreadTestSupport.accountWithIdentity(accounts, identities, provider, 100L, "opting-out-user");
        memberships.createMembership(workspace, meMemberId, Membership.WorkspaceRole.MEMBER);
        otherMemberId =
                SlackThreadTestSupport.accountWithIdentity(accounts, identities, provider, 200L, "co-participant");
        memberships.createMembership(workspace, otherMemberId, Membership.WorkspaceRole.MEMBER);
        github = provider;
        checks = new StoredCheckFixtures(context, fixtureRows, workspace, "optout-practice");

        identityResolver = mock(SlackConversationIdentityResolver.class);
        when(identityResolver.resolveAccountId(anyLong(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(identityResolver.resolveAccountId(workspaceId, TEAM, OPTING_OUT_SLACK_USER))
                .thenReturn(Optional.of(meMemberId));
        when(identityResolver.nativeSubject(eq(TEAM), anyString()))
                .thenAnswer(invocation -> new PersonIdentity(slackServerId, invocation.getArgument(1), TEAM));
        when(identityResolver.resolveActiveAccountId(any(Long.class), any(), any()))
                .thenReturn(Optional.empty());
        when(identityResolver.resolveLinkHolderAccountId(any(), anyString()))
                .thenAnswer(invocation -> accountIdentities.resolveHolderAccountId(
                        slackServerId, invocation.getArgument(1), invocation.getArgument(0)));
        providers = mock(GitProviderRegistry.class);
        when(providers.findServerId("SLACK", SlackConversationIdentityResolver.SLACK_SERVER_URL))
                .thenReturn(Optional.of(slackServerId));
        when(providers.resolveServerId("SLACK", SlackConversationIdentityResolver.SLACK_SERVER_URL))
                .thenReturn(slackServerId);

        handler = handlerWith(identityResolver);
    }

    /** The opt-out path from the App Home action to the erasure, with every Slack identity lookup on {@code resolver}. */
    private SlackInteractivityHandler handlerWith(SlackConversationIdentityResolver resolver) {
        return new SlackInteractivityHandler(
                mapper,
                resolver,
                mock(SlackAppHomeService.class),
                new SlackParticipantConsentService(
                        participantConsentRepository,
                        mock(SlackParticipantConsentGate.class),
                        journal,
                        new SlackChannelEvents(storedEvents, mapper),
                        new SlackPersonErasureService(
                                messageRepository,
                                threadRepository,
                                conversationFeedbackErasure,
                                mock(AgentActions.class),
                                providers,
                                contextFence,
                                events,
                                resolver,
                                mock(SlackLooks.class),
                                mock(OwnerScope.class)),
                        removals,
                        resolver,
                        mock(SlackChannelMembers.class)),
                journal,
                mock(PersonDataCopyFence.class),
                event -> {},
                mock(SlackInteractiveReplyAdapter.class));
    }

    /**
     * The person disconnected Slack on the settings page and then turns channel messages off in the App Home. The
     * disconnect disables the link but leaves it on the account, so the opt-out still erases the conversation checks
     * about that account, and only those.
     */
    @Test
    void shouldEraseTheConversationResultsWhenThePersonDisconnectedSlackBeforeTheOptOut() {
        var identity = new Identity();
        identity.setAccount(accounts.findById(meMemberId).orElseThrow());
        identity.setServerId(slackServerId);
        identity.setProviderUserKey(OPTING_OUT_SLACK_USER);
        identity.setProviderTeamId(TEAM);
        identity.setLinkedVia(Identity.LinkedVia.MANUAL);
        identity.setDisabledAt(Instant.now());
        identities.saveAndFlush(identity);
        handler = handlerWith(new SlackConversationIdentityResolver(
                providers, accountIdentities, accountMemberships, accountSummaries));
        insertMessage("me.1", meMemberId, OPTING_OUT_SLACK_USER);
        long threadId = insertThreadWithParticipants("root.1", meMemberId, otherMemberId);
        SlackThreadTestSupport.ThreadCheck meConv = checks.onThread(threadId, meMemberId);
        SlackThreadTestSupport.ThreadCheck otherConv = checks.onThread(threadId, otherMemberId);

        handleBlockActions(optOut(OPTING_OUT_SLACK_USER));

        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "me.1"))
                .isFalse();
        assertThat(participantIds(threadId)).containsExactly(otherMemberId);
        assertThat(responses.findById(meConv.responseId())).isEmpty();
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM review_check WHERE workspace_id = ? AND about_account_id = ?",
                        Long.class,
                        workspaceId,
                        meMemberId))
                .isZero();
        assertThat(checks.has(otherConv.checkId())).isTrue();
        assertThat(responses.findById(otherConv.responseId())).isPresent();
    }

    @Test
    @DisplayName("Channel-message opt-out records ingestion consent AND erases the person's data, sparing others + PR")
    void optOut_recordsConsent_andErasesPersonScopedData() {

        insertMessage("me.1", meMemberId, OPTING_OUT_SLACK_USER);
        insertMessage("other.1", otherMemberId, "UOTHER");
        long threadId = insertThreadWithParticipants("root.1", meMemberId, otherMemberId);
        SlackThreadTestSupport.ThreadCheck meConv = checks.onThread(threadId, meMemberId);
        UUID meObs = meConv.checkId();
        UUID meResponse = meConv.responseId();
        SlackThreadTestSupport.ThreadCheck otherConv = checks.onThread(threadId, otherMemberId);
        UUID otherObs = otherConv.checkId();
        UUID otherResponse = otherConv.responseId();
        UUID prObs = pullRequestCheck(meMemberId);

        handleBlockActions(optOut(OPTING_OUT_SLACK_USER));

        assertThat(participantConsentRepositoryRows.blocksIngestion(workspaceId, TEAM, OPTING_OUT_SLACK_USER))
                .isTrue();

        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "me.1"))
                .isFalse();
        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(
                        workspaceId, CHANNEL, "other.1"))
                .isTrue();

        assertThat(participantIds(threadId)).containsExactly(otherMemberId);

        assertThat(checks.has(meObs)).isFalse();
        assertThat(responses.findById(meResponse)).isEmpty();
        assertThat(checks.has(otherObs)).isTrue();
        assertThat(responses.findById(otherResponse)).isPresent();

        assertThat(checks.has(prObs)).isTrue();
    }

    /**
     * Another eraser holds the workspace's context fence. The opt-out does not wait for it: the consent, the raw
     * messages and the thread commit at once, with a stored publication for the person's conversation checks. Its
     * listener waits for the fence until the lock timeout, and the publication stays as failed. Once the holder
     * commits, the redelivery erases the checks.
     */
    @Test
    void shouldStoreTheOptOutAndEraseTheResultsLaterWhileAnotherEraserHoldsTheFence() throws Exception {
        insertMessage("me.1", meMemberId, OPTING_OUT_SLACK_USER);
        long threadId = insertThreadWithParticipants("root.1", meMemberId, otherMemberId);
        SlackThreadTestSupport.ThreadCheck meConv = checks.onThread(threadId, meMemberId);
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var holder = holdTheContextFence(held, release);
        try {
            assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();

            // Tests deliver after the commit on this thread: the listener waits for the fence and times out.
            handleBlockActions(optOut(OPTING_OUT_SLACK_USER));

            assertThat(holder).isNotDone();
            assertThat(participantConsentRepositoryRows.blocksIngestion(workspaceId, TEAM, OPTING_OUT_SLACK_USER))
                    .isTrue();
            assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(
                            workspaceId, CHANNEL, "me.1"))
                    .isFalse();
            assertThat(participantIds(threadId)).containsExactly(otherMemberId);
            assertThat(checks.has(meConv.checkId())).isTrue();
            assertThat(checkErasurePublications()).isEqualTo(1);
        } finally {
            release.countDown();
        }
        holder.get(10, TimeUnit.SECONDS);

        redeliverCheckErasure();

        await().pollInSameThread().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            assertThat(checks.has(meConv.checkId())).isFalse();
            assertThat(responses.findById(meConv.responseId())).isEmpty();
            assertThat(checkErasurePublications()).isZero();
        });
    }

    /**
     * The opting-out Slack user belongs to an unclaimed account when the opt-out stores the publication. Before the
     * redelivery, a sign-in absorbs that account into a claimed one and moves the checks with it, and the person then
     * disconnects Slack. The redelivery reads the account that holds the disabled Slack identity now and erases the
     * moved checks too.
     */
    @Test
    void shouldEraseTheResultsOfTheAbsorbingAccountWhenAnAbsorptionMovesThemBeforeTheRedelivery() throws Exception {
        var slackIdentity = new PersonIdentity(slackServerId, OPTING_OUT_SLACK_USER, TEAM);
        long unclaimed = people.ensureHuman(slackIdentity, "Slack author").requireAccountId();
        fixtureRows.update(
                "INSERT INTO membership(workspace_id,account_id,role) VALUES (?,?,'MEMBER')", workspaceId, unclaimed);
        when(identityResolver.resolveAccountId(workspaceId, TEAM, OPTING_OUT_SLACK_USER))
                .thenReturn(Optional.of(unclaimed));
        long threadId = insertThreadWithParticipants("root.1", unclaimed, otherMemberId);
        SlackThreadTestSupport.ThreadCheck slackConv = checks.onThread(threadId, unclaimed);
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var holder = holdTheContextFence(held, release);
        try {
            assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
            handleBlockActions(optOut(OPTING_OUT_SLACK_USER));
            assertThat(checkErasurePublications()).isEqualTo(1);
        } finally {
            release.countDown();
        }
        holder.get(10, TimeUnit.SECONDS);

        verifiedClaims.absorbUnclaimed(verifiedClaim(meMemberId, unclaimed, slackIdentity));
        assertThat(fixtureRows.queryForObject(
                        "SELECT about_account_id FROM review_check WHERE id = ?", Long.class, slackConv.checkId()))
                .isEqualTo(meMemberId);
        assertThat(fixtureRows.update(
                        "UPDATE identity SET disabled_at = now()"
                                + " WHERE server_id = ? AND provider_user_key = ? AND provider_team_id = ?",
                        slackServerId,
                        OPTING_OUT_SLACK_USER,
                        TEAM))
                .isEqualTo(1);

        redeliverCheckErasure();

        await().pollInSameThread().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            assertThat(checks.has(slackConv.checkId())).isFalse();
            assertThat(responses.findById(slackConv.responseId())).isEmpty();
            assertThat(fixtureRows.queryForObject(
                            "SELECT count(*) FROM review_check WHERE workspace_id = ? AND about_account_id IN (?, ?)",
                            Long.class,
                            workspaceId,
                            unclaimed,
                            meMemberId))
                    .isZero();
            // A completed publication is deleted; a failed one stays for the next redelivery.
            assertThat(checkErasurePublications()).isZero();
        });
    }

    @Test
    @UnboundEntryPoint
    void shouldEraseTheStoredWorkspaceOnlyInThePublishingOrganization() {
        var publisher = fixtureSql.first();
        var check = publisher.bind().call(() -> {
            long thread = insertThreadWithParticipants("root.1", meMemberId, otherMemberId);
            return checks.onThread(thread, meMemberId);
        });
        String host = "other-slack.example.test";
        long otherId = Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "INSERT INTO organization(host,name) VALUES (?, 'Other') RETURNING id", Long.class, host));
        var other = new OrganizationContext(otherId, host, false);
        var erasure = listener(identityResolver);
        var event = new SlackPersonErasureService.OptOutCheckErasure(workspaceId, meMemberId, null);
        Runnable deliver = () -> transactions.executeWithoutResult(status -> erasure.onOptOutCheckErasure(event));

        other.bind().run(deliver);
        publisher.bind().run(() -> {
            assertThat(checks.has(check.checkId())).isTrue();
            deliver.run();
            assertThat(checks.has(check.checkId())).isFalse();
        });
    }

    private SlackPersonErasureService listener(SlackConversationIdentityResolver resolver) {
        return new SlackPersonErasureService(
                messageRepository,
                threadRepository,
                conversationFeedbackErasure,
                mock(AgentActions.class),
                providers,
                contextFence,
                events,
                resolver,
                mock(SlackLooks.class),
                owners);
    }

    /**
     * A sign-in absorbs the opting-out person's unclaimed account and commits right after the deferred erasure reads
     * the holder of the Slack identity. The erasure of the stored account comes before that read, so it already holds
     * the checks and the absorption moves none of them. A read before that erasure would see the old holder, and the
     * absorption would move the checks away from the account that the erasure then selects.
     */
    @Test
    @UnboundEntryPoint
    void shouldLeaveNoResultWhenAnAbsorptionCommitsRightAfterTheErasureReadsTheLinkHolder() throws Exception {
        // Redelivery restores the publisher's organization. The listener must bind the stored workspace.
        fixtureSql.first().bind().call(() -> {
            raceRedeliveryWithAbsorption();
            return null;
        });
    }

    private void raceRedeliveryWithAbsorption() throws Exception {
        var slackIdentity = new PersonIdentity(slackServerId, OPTING_OUT_SLACK_USER, TEAM);
        long unclaimed = people.ensureHuman(slackIdentity, "Slack author").requireAccountId();
        fixtureRows.update(
                "INSERT INTO membership(workspace_id,account_id,role) VALUES (?,?,'MEMBER')", workspaceId, unclaimed);
        long threadId = insertThreadWithParticipants("root.1", unclaimed, otherMemberId);
        SlackThreadTestSupport.ThreadCheck slackConv = checks.onThread(threadId, unclaimed);
        // A sign-in has the organization and no workspace.
        var signIn = OrganizationJobs.capture(
                () -> verifiedClaims.absorbUnclaimed(verifiedClaim(meMemberId, unclaimed, slackIdentity)));
        var absorption = new AtomicReference<CompletableFuture<Void>>();
        var absorptionWaitedForTheErasure = new AtomicBoolean();
        var racing = mock(SlackConversationIdentityResolver.class);
        when(racing.resolveLinkHolderAccountId(any(), anyString())).thenAnswer(invocation -> {
            Optional<Long> holder = accountIdentities.resolveHolderAccountId(
                    slackServerId, invocation.getArgument(1), invocation.getArgument(0));
            long erasureSession =
                    Objects.requireNonNull(fixtureRows.queryForObject("SELECT pg_backend_pid()", Long.class));
            var absorbing = CompletableFuture.runAsync(signIn);
            absorption.set(absorbing);
            // It commits now, or it waits for rows that this erasure already locked. Awaitility polls on its own
            // thread, so the query below runs outside the erasure's transaction.
            await().atMost(Duration.ofSeconds(10)).until(() -> {
                if (anotherSessionWaitsFor(erasureSession)) absorptionWaitedForTheErasure.set(true);
                return absorbing.isDone() || absorptionWaitedForTheErasure.get();
            });
            return holder;
        });
        var erasure = listener(racing);

        try {
            transactions.executeWithoutResult(status -> erasure.onOptOutCheckErasure(
                    new SlackPersonErasureService.OptOutCheckErasure(workspaceId, unclaimed, slackIdentity)));
        } finally {
            // A failed erasure must not leave the absorption running into the next test.
            var started = absorption.get();
            if (started != null) await().atMost(Duration.ofSeconds(30)).until(started::isDone);
        }
        Objects.requireNonNull(absorption.get()).get();

        assertThat(absorptionWaitedForTheErasure).isTrue();

        assertThat(accountIdentities.resolveHolderAccountId(slackServerId, OPTING_OUT_SLACK_USER, TEAM))
                .contains(meMemberId);
        assertThat(checks.has(slackConv.checkId())).isFalse();
        assertThat(responses.findById(slackConv.responseId())).isEmpty();
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM review_check WHERE workspace_id = ? AND about_account_id IN (?, ?)",
                        Long.class,
                        workspaceId,
                        unclaimed,
                        meMemberId))
                .isZero();
    }

    private boolean anotherSessionWaitsFor(long session) {
        Long waiting = fixtureRows.queryForObject(
                "SELECT count(*) FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))", Long.class, session);
        return waiting != null && waiting > 0;
    }

    /** Another eraser's transaction holds the workspace's context fence until {@code release}. */
    private CompletableFuture<Void> holdTheContextFence(CountDownLatch held, CountDownLatch release) {
        return CompletableFuture.runAsync(OrganizationJobs.capture(() -> transactions.executeWithoutResult(status -> {
            contextFence.exclude(List.of(workspaceId));
            held.countDown();
            try {
                assertThat(release.await(50, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        })));
    }

    /** The redelivery's backoff counts from the last attempt: move the attempt back instead of waiting for it. */
    private void redeliverCheckErasure() {
        Timestamp before = Timestamp.from(Instant.parse("2001-01-01T00:00:00Z"));
        fixtureRows.update(
                """
                UPDATE event_publication SET publication_date = ?, last_resubmission_date = ?
                WHERE event_type = ? AND CAST(serialized_event AS jsonb)->>'workspaceId' = ?
                """,
                before,
                before,
                SlackPersonErasureService.OptOutCheckErasure.class.getName(),
                Long.toString(workspaceId));
        failedPublications.resubmit(ResubmissionOptions.defaults()
                .withFilter(publication ->
                        publication.getEvent() instanceof SlackPersonErasureService.OptOutCheckErasure erasure
                                && erasure.workspaceId() == workspaceId));
    }

    /** The stored publications of this workspace's deferred check erasure; a completed one is deleted. */
    private long checkErasurePublications() {
        Long count = fixtureRows.queryForObject(
                """
                SELECT count(*) FROM event_publication
                WHERE event_type = ? AND CAST(serialized_event AS jsonb)->>'workspaceId' = ?
                """,
                Long.class,
                SlackPersonErasureService.OptOutCheckErasure.class.getName(),
                Long.toString(workspaceId));
        return Objects.requireNonNull(count);
    }

    @Test
    @DisplayName("unlinked Slack user opt-out deletes raw messages by Slack user id")
    void optOut_unlinkedUser_erasesRawMessagesBySlackUserId() {
        String unlinkedSlackUser = "UUNLINKED";
        insertUnlinkedMessage("unlinked.1", unlinkedSlackUser);
        insertMessage("other.1", otherMemberId, "UOTHER");

        var optOut =
                action(SlackAppHomeService.ACTION_CHANNEL_MESSAGES_OPT_OUT, unlinkedSlackUser, "1793000010.000100");
        handleBlockActions(optOut);
        fixtureSql
                .transactionsOf(workspaceId)
                .executeWithoutResult(
                        status -> handler.receive(SlackEventFixture.click(workspaceId, optOut, Instant.now())));

        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(
                        workspaceId, CHANNEL, "unlinked.1"))
                .isFalse();
        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(
                        workspaceId, CHANNEL, "other.1"))
                .isTrue();
        assertThat(participantConsentRepositoryRows.blocksIngestion(workspaceId, TEAM, unlinkedSlackUser))
                .isTrue();

        assertThat(fixtureRows.queryForList(
                        """
                        SELECT jsonb_exists(refs, 'decidedAt') AND (refs - 'decidedAt') = jsonb_build_object(
                            'workspaceId', CAST(? AS bigint),
                            'slackTeamId', CAST(? AS text),
                            'slackUserIds', jsonb_build_array(CAST(? AS text)),
                            'scope', 'MONITORED_CHANNELS')
                        FROM privacy_journal
                        WHERE kind='SLACK_PARTICIPANT_WITHDRAWN' AND refs->>'workspaceId'=?
                        """, Boolean.class, workspaceId, TEAM, unlinkedSlackUser, Long.toString(workspaceId)))
                .containsExactly(true);
    }

    @Test
    @DisplayName("an opt-out that Slack delivers after a later opt-in keeps the opt-in and erases nothing")
    void shouldKeepTheLaterOptInAndEraseNothingWhenAnEarlierOptOutArrivesLate() {
        insertMessage("me.after-opt-in", meMemberId, OPTING_OUT_SLACK_USER);

        handleBlockActions(
                action(SlackAppHomeService.ACTION_CHANNEL_MESSAGES_OPT_IN, OPTING_OUT_SLACK_USER, "1793000010.000100"));
        handleBlockActions(action(
                SlackAppHomeService.ACTION_CHANNEL_MESSAGES_OPT_OUT, OPTING_OUT_SLACK_USER, "1793000000.000100"));

        assertThat(participantConsentRepositoryRows.blocksIngestion(workspaceId, TEAM, OPTING_OUT_SLACK_USER))
                .isFalse();
        assertThat(messageRepositoryRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(
                        workspaceId, CHANNEL, "me.after-opt-in"))
                .isTrue();
    }

    @Test
    void shouldEndOnlyThePersonsOwnChannelMessagesWhenTheyWaitOrFailed() {
        String own = """
            {"team_id":"T1","event":{"type":"message","channel_type":"%s","user":"UME","ts":"1793000000.000100",
             "text":"%s"}}\
            """;
        String ownEdit = """
            {"team_id":"T1","event":{"type":"message","subtype":"message_changed","message":{"user":"UME","text":"words"},
             "previous_message":{"user":"UME","text":"old words"}}}\
            """;
        long waiting = event("QUEUED", own.formatted("channel", "words"));
        long group = event("QUEUED", own.formatted("mpim", "words with \\u0000, \\ud800, \\\\ and \\\""));
        long leased = event("LEASED", ownEdit);
        long failed = event("DEAD", own.formatted("group", "words"));
        long handled = event("DONE", "");
        List<Long> others = List.of(
                event("QUEUED", ownEdit.replace("T1", "T2")),
                event("QUEUED", own.formatted("im", "words for Hephaestus")),
                event("QUEUED", """
                    {"team_id":"T1","event":{"type":"message","channel_type":"channel","user":"UOTHER","text":"<@UME> hello"}}\
                    """),
                event("QUEUED", """
                    {"team_id":"T1","event":{"type":"message","subtype":"message_deleted","channel":"C1","deleted_ts":"1.1"}}\
                    """),
                event(
                        "QUEUED",
                        "{\"team_id\":\"T1\",\"event\":{\"type\":\"member_joined_channel\",\"user\":\"UME\"}}"));

        handleBlockActions(optOut(OPTING_OUT_SLACK_USER));

        for (long ended : List.of(waiting, group, leased, failed, handled))
            assertThat(eventState(ended)).isEqualTo("DONE/0");
        for (long other : others)
            assertThat(eventState(other)).startsWith("QUEUED/").isNotEqualTo("QUEUED/0");
        assertThatThrownBy(() -> WorkFixtures.inWorkspace(
                        workspaceId, () -> eventStore.claimStep(leased, 1, "slack.message.edit")))
                .hasMessageContaining("lease-lost");
    }

    @Test
    void shouldFindTheWordsOfAPersonOnlyInTheWorkspaceWhereTheyWroteThem() {
        long second = workspaceWithChannel("slack-words-second", "T2", meMemberId);
        long without = workspaceWithChannel("slack-words-without", "T3", otherMemberId);
        insertWords(workspaceId, meMemberId, "The first retry hides the real failure.");
        insertWords(second, meMemberId, "The second cache never expires here.");
        insertWords(without, otherMemberId, "The words of a person who stays.");

        assertThat(wordsOfMe(workspaceId)).containsExactly("The first retry hides the real failure.");
        assertThat(wordsOfMe(second)).containsExactly("The second cache never expires here.");
        assertThat(wordsOfMe(without)).isEmpty();
    }

    private long workspaceWithChannel(String slug, String team, long member) {
        var created = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace(slug));
        memberships.createMembership(created, member, Membership.WorkspaceRole.MEMBER);
        long id = created.getId();
        long connection =
                SlackThreadTestSupport.connect(connections, id, team).ref().connectionId();
        new SlackThreadTestSupport(fixtureRows, connection).seedChannel(id, team, CHANNEL, "ACTIVE");
        return id;
    }

    private void insertWords(long workspace, long author, String text) {
        fixtureRows.update("""
                INSERT INTO slack.message
                    (workspace_id,connection_id,slack_team_id,slack_channel_id,slack_ts,author_account_id,text)
                SELECT workspace_id,connection_id,slack_team_id,slack_channel_id,'1795680900.000001',?,?
                FROM slack.channel WHERE workspace_id=?
                """, author, text, workspace);
    }

    /** What the other stores look for in this workspace when the person is erased. */
    private List<String> wordsOfMe(long workspace) {
        var person = new PersonScope(meMemberId, List.of(), List.of());
        var words = new ArrayList<String>();
        texts.stream()
                .filter(store -> store.tables().contains("slack.message"))
                .forEach(store ->
                        store.collect(new TextErasure.Request(UUID.randomUUID(), workspace, person), words::add));
        return words;
    }

    private long event(String state, String payload) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                """
                INSERT INTO provider_event
                  (workspace_id, provider, subject, scope_key, delivery_key, about, payload, state, attempt, failures,
                   lease_epoch, available_at, leased_until, ended_at, error_class)
                VALUES (?, 'slack', 'slack.T1.C1.message', ?, ?, '{}', convert_to(?, 'UTF8'), ?, 0, 0, 1,
                        now() + interval '1 day',
                        CASE WHEN ? = 'LEASED' THEN now() + interval '5 minutes' END,
                        CASE WHEN ? IN ('DONE', 'DEAD') THEN now() END, CASE WHEN ? = 'DEAD' THEN 'TestFailure' END)
                RETURNING id
                """,
                Long.class,
                workspaceId,
                workspaceId + ":slack.T1.C1",
                UUID.randomUUID().toString(),
                payload,
                state,
                state,
                state,
                state));
    }

    /** The state of the event and the length of its payload. */
    private String eventState(long id) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT state || '/' || length(payload) FROM provider_event WHERE id = ?", String.class, id));
    }

    private void handleBlockActions(ObjectNode action) {
        OrganizationJobs.workspace(workspaceId)
                .run(() -> transactions.executeWithoutResult(
                        status -> handler.receive(SlackEventFixture.click(workspaceId, action, Instant.now()))));
    }

    private ObjectNode optOut(String slackUserId) {
        return action(SlackAppHomeService.ACTION_CHANNEL_MESSAGES_OPT_OUT, slackUserId, null);
    }

    private ObjectNode action(String actionId, String slackUserId, @Nullable String actionTs) {
        ObjectNode payload = mapper.createObjectNode();
        payload.put("type", "block_actions");
        payload.putObject("team").put("id", TEAM);
        payload.putObject("user").put("id", slackUserId);
        payload.putObject("channel").put("id", CHANNEL);
        ArrayNode actions = payload.putArray("actions");
        ObjectNode action = actions.addObject();
        action.put("action_id", actionId);
        if (actionTs != null) {
            action.put("action_ts", actionTs);
        }
        return payload;
    }

    private void insertMessage(String slackTs, long authorAccountId, String authorSlackUserId) {
        fixtureRows.update(
                "INSERT INTO slack.message (workspace_id, connection_id, slack_team_id, slack_channel_id, slack_ts,"
                        + " author_slack_user_id, author_account_id, ingested_at) VALUES (?, ?, ?, ?, ?, ?, ?, now())",
                workspaceId,
                connectionId,
                TEAM,
                CHANNEL,
                slackTs,
                authorSlackUserId,
                authorAccountId);
    }

    private void insertUnlinkedMessage(String slackTs, String authorSlackUserId) {
        fixtureRows.update(
                "INSERT INTO slack.message (workspace_id, connection_id, slack_team_id, slack_channel_id, slack_ts,"
                        + " author_slack_user_id, author_account_id, ingested_at) VALUES (?, ?, ?, ?, ?, ?, NULL, now())",
                workspaceId,
                connectionId,
                TEAM,
                CHANNEL,
                slackTs,
                authorSlackUserId);
    }

    private long insertThreadWithParticipants(String threadTs, long... members) {
        var item = new SlackThreadTestSupport(fixtureRows, connectionId)
                .seedThread(
                        workspaceId,
                        CHANNEL,
                        threadTs,
                        "1700000000.000000",
                        1,
                        Arrays.toString(members).replace('[', '{').replace(']', '}'));
        return Objects.requireNonNull(threadRepositoryRows.threadId(item));
    }

    private List<Long> participantIds(long threadId) {
        Long[] ids = fixtureRows.queryForObject(
                "SELECT participant_account_ids FROM slack.thread WHERE id = ?",
                (rs, n) -> (Long[]) rs.getArray(1).getArray(),
                threadId);
        return List.of(ids);
    }

    private UUID pullRequestCheck(long account) {
        var space = workspaceRepository.findById(workspaceId).orElseThrow();
        WorkspaceTestFixtures.connectGitHubApp(connections, space, 7777L);
        long connection = WorkspaceTestFixtures.connectionOf(space);
        var place = StoredWorkFixtures.place(jdbcTemplate, github, "team/project", 7777L, "PRIVATE");
        StoredWorkFixtures.connect(jdbcTemplate, space.getId(), connection, place);
        var item = StoredWorkFixtures.work(jdbcTemplate, place, true, 1, "Other work", null)
                .select(space.getId(), connection);
        return checks.on(item, account);
    }
}
