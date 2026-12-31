package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.interactivity;

import static de.tum.cit.aet.hephaestus.accounts.auth.oauth.VerifiedAccountClaimFixture.verifiedClaim;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.PeopleRegistryService;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.actions.action.AgentActions;
import de.tum.cit.aet.hephaestus.connections.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentoring.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.SlackEventFixture;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackConversationIdentityResolver;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackChannelEvents;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackConversationService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackParticipantConsentService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackPersonErasureService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackInteractiveReplyAdapter;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.onboarding.SlackAppHomeService;
import de.tum.cit.aet.hephaestus.mentoring.runtime.ToolDisconnects;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.ConversationFeedbackErasure;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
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
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.events.FailedEventPublications;
import org.springframework.modulith.events.ResubmissionOptions;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

class SlackAppHomeOptOutErasureIntegrationTest extends BaseIntegrationTest {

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
    private ReviewPracticeRepository assignments;

    @Autowired
    private ReviewItemRepository reviewItems;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private ItemIndexService items;

    @Autowired
    private SlackMessageRepository messageRepository;

    @Autowired
    private SlackThreadRepository threadRepository;

    @Autowired
    private SlackParticipantConsentRepository participantConsentRepository;

    @Autowired
    private ConversationFeedbackErasure conversationFeedbackErasure;

    @Autowired
    private ConversationContextFence contextFence;

    @Autowired
    private ResultRepository practiceResultRepository;

    @Autowired
    private FeedbackRepository feedbackRepository;

    @Autowired
    private FeedbackBasisRepository feedbackEvidenceRepository;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationRepository conversationRepository;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private IdentityProviderRepository identityProviderRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private PrivacyJournal journal;

    @Autowired
    private TransactionTemplate transactions;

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

    private final JsonMapper mapper = JsonMapper.builder().build();

    private SlackInteractivityHandler handler;
    private SlackConversationIdentityResolver identityResolver;
    private GitProviderRegistry providers;
    private long slackProviderId;
    private long workspaceId;
    private long meMemberId;
    private long otherMemberId;
    private Practice practice;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        IdentityProvider provider = identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> identityProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        slackProviderId = Objects.requireNonNull(identityProviderRepository
                .saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com"))
                .getId());
        Workspace workspace = workspaceRepository.save(WorkspaceTestFixtures.activeWorkspace("slack-optout-erase"));
        workspaceId = workspace.getId();
        meMemberId =
                SlackThreadTestSupport.accountWithIdentity(accounts, identities, provider, 100L, "opting-out-user");
        memberships.createMembership(workspace, meMemberId, Membership.WorkspaceRole.MEMBER);
        otherMemberId =
                SlackThreadTestSupport.accountWithIdentity(accounts, identities, provider, 200L, "co-participant");
        memberships.createMembership(workspace, otherMemberId, Membership.WorkspaceRole.MEMBER);
        practice = savePractice(workspace);

        identityResolver = mock(SlackConversationIdentityResolver.class);
        when(identityResolver.resolveAccountId(anyLong(), anyString(), anyString()))
                .thenReturn(Optional.empty());
        when(identityResolver.resolveAccountId(workspaceId, TEAM, OPTING_OUT_SLACK_USER))
                .thenReturn(Optional.of(meMemberId));
        when(identityResolver.nativeSubject(eq(TEAM), anyString()))
                .thenAnswer(invocation -> new PersonIdentity(slackProviderId, invocation.getArgument(1), TEAM));
        when(identityResolver.resolveActiveAccountId(any(Long.class), any(), any()))
                .thenReturn(Optional.empty());
        when(identityResolver.resolveLinkHolderAccountId(any(), anyString()))
                .thenAnswer(invocation -> accountIdentities.resolveHolderAccountId(
                        slackProviderId, invocation.getArgument(1), invocation.getArgument(0)));
        providers = mock(GitProviderRegistry.class);
        when(providers.findProviderId("SLACK", SlackConversationIdentityResolver.SLACK_SERVER_URL))
                .thenReturn(Optional.of(slackProviderId));
        when(providers.resolveProviderId("SLACK", SlackConversationIdentityResolver.SLACK_SERVER_URL))
                .thenReturn(slackProviderId);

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
                                mock(SlackChannelConsentEventRepository.class),
                                mock(ToolDisconnects.class)),
                        removals,
                        resolver,
                        mock(SlackChannelMembers.class)),
                journal,
                mock(PersonDataCopyFence.class),
                event -> {},
                mock(SlackInteractiveReplyAdapter.class),
                mock(SlackConversationService.class));
    }

    /**
     * The person disconnected Slack on the settings page and then turns channel messages off in the App Home. The
     * disconnect disables the link but leaves it on the account, so the opt-out still erases the conversation results
     * about that account, and only those.
     */
    @Test
    void shouldEraseTheConversationResultsWhenThePersonDisconnectedSlackBeforeTheOptOut() {
        var identity = new Identity();
        identity.setAccount(accounts.findById(meMemberId).orElseThrow());
        identity.setProviderId(slackProviderId);
        identity.setProviderUserKey(OPTING_OUT_SLACK_USER);
        identity.setProviderTeamId(TEAM);
        identity.setLinkedVia(Identity.LinkedVia.MANUAL);
        identity.setDisabledAt(Instant.now());
        identities.saveAndFlush(identity);
        handler = handlerWith(new SlackConversationIdentityResolver(
                providers, accountIdentities, accountMemberships, accountSummaries));
        insertMessage("me.1", meMemberId, OPTING_OUT_SLACK_USER);
        long threadId = insertThreadWithParticipants("root.1", meMemberId, otherMemberId);
        SlackThreadTestSupport.BoundConversation meConv = seedBoundConversation(threadId, meMemberId);
        SlackThreadTestSupport.BoundConversation otherConv = seedBoundConversation(threadId, otherMemberId);

        handleBlockActions(optOut(OPTING_OUT_SLACK_USER));

        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "me.1"))
                .isFalse();
        assertThat(participantIds(threadId)).containsExactly(otherMemberId);
        assertThat(feedbackRepository.findById(meConv.feedbackId())).isEmpty();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM result WHERE workspace_id = ? AND about_account_id = ?",
                        Long.class,
                        workspaceId,
                        meMemberId))
                .isZero();
        assertThat(practiceResultRepository.findById(otherConv.resultId())).isPresent();
        assertThat(feedbackRepository.findById(otherConv.feedbackId())).isPresent();
    }

    @Test
    @DisplayName("Channel-message opt-out records ingestion consent AND erases the person's data, sparing others + PR")
    void optOut_recordsConsent_andErasesPersonScopedData() {

        insertMessage("me.1", meMemberId, OPTING_OUT_SLACK_USER);
        insertMessage("other.1", otherMemberId, "UOTHER");
        long threadId = insertThreadWithParticipants("root.1", meMemberId, otherMemberId);
        SlackThreadTestSupport.BoundConversation meConv = seedBoundConversation(threadId, meMemberId);
        UUID meObs = meConv.resultId();
        UUID meFb = meConv.feedbackId();
        SlackThreadTestSupport.BoundConversation otherConv = seedBoundConversation(threadId, otherMemberId);
        UUID otherObs = otherConv.resultId();
        UUID otherFb = otherConv.feedbackId();
        UUID prObs = seedResult(ScmItemEvents.PULL_REQUEST, 7777L, meMemberId);
        UUID myDmId = seedOwnConversationDm();

        handleBlockActions(optOut(OPTING_OUT_SLACK_USER));

        assertThat(participantConsentRepository.blocksIngestion(workspaceId, TEAM, OPTING_OUT_SLACK_USER))
                .isTrue();

        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "me.1"))
                .isFalse();
        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "other.1"))
                .isTrue();

        assertThat(participantIds(threadId)).containsExactly(otherMemberId);

        assertThat(practiceResultRepository.findById(meObs)).isEmpty();
        assertThat(feedbackRepository.findById(meFb)).isEmpty();
        assertThat(practiceResultRepository.findById(otherObs)).isPresent();
        assertThat(feedbackRepository.findById(otherFb)).isPresent();

        assertThat(practiceResultRepository.findById(prObs)).isPresent();

        assertThat(conversationRepository.findById(myDmId)).isPresent();
    }

    /**
     * Another eraser holds the workspace's context fence. The opt-out does not wait for it: the consent, the raw
     * messages and the thread commit at once, with a stored publication for the person's conversation results. Its
     * listener waits for the fence until the lock timeout, and the publication stays as failed. Once the holder
     * commits, the redelivery erases the results.
     */
    @Test
    void shouldStoreTheOptOutAndEraseTheResultsLaterWhileAnotherEraserHoldsTheFence() throws Exception {
        insertMessage("me.1", meMemberId, OPTING_OUT_SLACK_USER);
        long threadId = insertThreadWithParticipants("root.1", meMemberId, otherMemberId);
        SlackThreadTestSupport.BoundConversation meConv = seedBoundConversation(threadId, meMemberId);
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var holder = holdTheContextFence(held, release);
        try {
            assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();

            // Tests deliver after the commit on this thread: the listener waits for the fence and times out.
            handleBlockActions(optOut(OPTING_OUT_SLACK_USER));

            assertThat(holder).isNotDone();
            assertThat(participantConsentRepository.blocksIngestion(workspaceId, TEAM, OPTING_OUT_SLACK_USER))
                    .isTrue();
            assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "me.1"))
                    .isFalse();
            assertThat(participantIds(threadId)).containsExactly(otherMemberId);
            assertThat(practiceResultRepository.findById(meConv.resultId())).isPresent();
            assertThat(resultErasurePublications()).isEqualTo(1);
        } finally {
            release.countDown();
        }
        holder.get(10, TimeUnit.SECONDS);

        redeliverResultErasure();

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            assertThat(practiceResultRepository.findById(meConv.resultId())).isEmpty();
            assertThat(feedbackRepository.findById(meConv.feedbackId())).isEmpty();
            assertThat(resultErasurePublications()).isZero();
        });
    }

    /**
     * The opting-out Slack user belongs to an unclaimed account when the opt-out stores the publication. Before the
     * redelivery, a sign-in absorbs that account into a claimed one and moves the results with it, and the person then
     * disconnects Slack. The redelivery reads the account that holds the disabled Slack identity now and erases the
     * moved results too.
     */
    @Test
    void shouldEraseTheResultsOfTheAbsorbingAccountWhenAnAbsorptionMovesThemBeforeTheRedelivery() throws Exception {
        var slackIdentity = new PersonIdentity(slackProviderId, OPTING_OUT_SLACK_USER, TEAM);
        long unclaimed = people.ensureHuman(slackIdentity, "Slack author").requireAccountId();
        jdbcTemplate.update(
                "INSERT INTO membership(workspace_id,account_id,role) VALUES (?,?,'MEMBER')", workspaceId, unclaimed);
        when(identityResolver.resolveAccountId(workspaceId, TEAM, OPTING_OUT_SLACK_USER))
                .thenReturn(Optional.of(unclaimed));
        long threadId = insertThreadWithParticipants("root.1", unclaimed, otherMemberId);
        SlackThreadTestSupport.BoundConversation slackConv = seedBoundConversation(threadId, unclaimed);
        var held = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var holder = holdTheContextFence(held, release);
        try {
            assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
            handleBlockActions(optOut(OPTING_OUT_SLACK_USER));
            assertThat(resultErasurePublications()).isEqualTo(1);
        } finally {
            release.countDown();
        }
        holder.get(10, TimeUnit.SECONDS);

        people.absorbUnclaimed(verifiedClaim(meMemberId, unclaimed, slackIdentity));
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT about_account_id FROM result WHERE id = ?", Long.class, slackConv.resultId()))
                .isEqualTo(meMemberId);
        assertThat(jdbcTemplate.update(
                        "UPDATE identity SET disabled_at = now()"
                                + " WHERE provider_id = ? AND provider_user_key = ? AND provider_team_id = ?",
                        slackProviderId,
                        OPTING_OUT_SLACK_USER,
                        TEAM))
                .isEqualTo(1);

        redeliverResultErasure();

        await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> {
            assertThat(practiceResultRepository.findById(slackConv.resultId())).isEmpty();
            assertThat(feedbackRepository.findById(slackConv.feedbackId())).isEmpty();
            assertThat(jdbcTemplate.queryForObject(
                            "SELECT count(*) FROM result WHERE workspace_id = ? AND about_account_id IN (?, ?)",
                            Long.class,
                            workspaceId,
                            unclaimed,
                            meMemberId))
                    .isZero();
            // A completed publication is deleted; a failed one stays for the next redelivery.
            assertThat(resultErasurePublications()).isZero();
        });
    }

    /**
     * A sign-in absorbs the opting-out person's unclaimed account and commits right after the deferred erasure reads
     * the holder of the Slack identity. The erasure of the stored account comes before that read, so it already holds
     * the results and the absorption moves none of them. A read before that erasure would see the old holder, and the
     * absorption would move the results away from the account that the erasure then selects.
     */
    @Test
    void shouldLeaveNoResultWhenAnAbsorptionCommitsRightAfterTheErasureReadsTheLinkHolder() throws Exception {
        var slackIdentity = new PersonIdentity(slackProviderId, OPTING_OUT_SLACK_USER, TEAM);
        long unclaimed = people.ensureHuman(slackIdentity, "Slack author").requireAccountId();
        jdbcTemplate.update(
                "INSERT INTO membership(workspace_id,account_id,role) VALUES (?,?,'MEMBER')", workspaceId, unclaimed);
        long threadId = insertThreadWithParticipants("root.1", unclaimed, otherMemberId);
        SlackThreadTestSupport.BoundConversation slackConv = seedBoundConversation(threadId, unclaimed);
        var absorption = new AtomicReference<CompletableFuture<Void>>();
        var absorptionWaitedForTheErasure = new AtomicBoolean();
        var racing = mock(SlackConversationIdentityResolver.class);
        when(racing.resolveLinkHolderAccountId(any(), anyString())).thenAnswer(invocation -> {
            Optional<Long> holder = accountIdentities.resolveHolderAccountId(
                    slackProviderId, invocation.getArgument(1), invocation.getArgument(0));
            long erasureSession =
                    Objects.requireNonNull(jdbcTemplate.queryForObject("SELECT pg_backend_pid()", Long.class));
            var absorbing = CompletableFuture.runAsync(
                    () -> people.absorbUnclaimed(verifiedClaim(meMemberId, unclaimed, slackIdentity)));
            absorption.set(absorbing);
            // It commits now, or it waits for rows that this erasure already locked. Awaitility polls on its own
            // thread, so the query below runs outside the erasure's transaction.
            await().atMost(Duration.ofSeconds(10)).until(() -> {
                if (anotherSessionWaitsFor(erasureSession)) absorptionWaitedForTheErasure.set(true);
                return absorbing.isDone() || absorptionWaitedForTheErasure.get();
            });
            return holder;
        });
        var erasure = new SlackPersonErasureService(
                messageRepository,
                threadRepository,
                conversationFeedbackErasure,
                mock(AgentActions.class),
                providers,
                contextFence,
                events,
                racing,
                mock(SlackChannelConsentEventRepository.class),
                mock(ToolDisconnects.class));

        try {
            transactions.executeWithoutResult(status -> erasure.onOptOutResultErasure(
                    new SlackPersonErasureService.OptOutResultErasure(workspaceId, unclaimed, slackIdentity)));
        } finally {
            // A failed erasure must not leave the absorption running into the next test.
            var started = absorption.get();
            if (started != null) await().atMost(Duration.ofSeconds(30)).until(started::isDone);
        }
        Objects.requireNonNull(absorption.get()).get();

        assertThat(absorptionWaitedForTheErasure).isTrue();

        assertThat(accountIdentities.resolveHolderAccountId(slackProviderId, OPTING_OUT_SLACK_USER, TEAM))
                .contains(meMemberId);
        assertThat(practiceResultRepository.findById(slackConv.resultId())).isEmpty();
        assertThat(feedbackRepository.findById(slackConv.feedbackId())).isEmpty();
        assertThat(jdbcTemplate.queryForObject(
                        "SELECT count(*) FROM result WHERE workspace_id = ? AND about_account_id IN (?, ?)",
                        Long.class,
                        workspaceId,
                        unclaimed,
                        meMemberId))
                .isZero();
    }

    private boolean anotherSessionWaitsFor(long session) {
        Long waiting = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid))", Long.class, session);
        return waiting != null && waiting > 0;
    }

    /** Another eraser's transaction holds the workspace's context fence until {@code release}. */
    private CompletableFuture<Void> holdTheContextFence(CountDownLatch held, CountDownLatch release) {
        return CompletableFuture.runAsync(() -> transactions.executeWithoutResult(status -> {
            contextFence.exclude(List.of(workspaceId));
            held.countDown();
            try {
                assertThat(release.await(50, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }));
    }

    /** The redelivery's backoff counts from the last attempt: move the attempt back instead of waiting for it. */
    private void redeliverResultErasure() {
        Timestamp before = Timestamp.from(Instant.parse("2001-01-01T00:00:00Z"));
        jdbcTemplate.update(
                """
                UPDATE event_publication SET publication_date = ?, last_resubmission_date = ?
                WHERE event_type = ? AND CAST(serialized_event AS jsonb)->>'workspaceId' = ?
                """,
                before,
                before,
                SlackPersonErasureService.OptOutResultErasure.class.getName(),
                Long.toString(workspaceId));
        failedPublications.resubmit(ResubmissionOptions.defaults()
                .withFilter(publication ->
                        publication.getEvent() instanceof SlackPersonErasureService.OptOutResultErasure erasure
                                && erasure.workspaceId() == workspaceId));
    }

    /** The stored publications of this workspace's deferred result erasure; a completed one is deleted. */
    private long resultErasurePublications() {
        Long count = jdbcTemplate.queryForObject(
                """
                SELECT count(*) FROM event_publication
                WHERE event_type = ? AND CAST(serialized_event AS jsonb)->>'workspaceId' = ?
                """,
                Long.class,
                SlackPersonErasureService.OptOutResultErasure.class.getName(),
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
        transactions.executeWithoutResult(
                status -> handler.receive(SlackEventFixture.click(workspaceId, optOut, Instant.now())));

        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "unlinked.1"))
                .isFalse();
        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, CHANNEL, "other.1"))
                .isTrue();
        assertThat(participantConsentRepository.blocksIngestion(workspaceId, TEAM, unlinkedSlackUser))
                .isTrue();

        assertThat(jdbcTemplate.queryForList(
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

        assertThat(participantConsentRepository.blocksIngestion(workspaceId, TEAM, OPTING_OUT_SLACK_USER))
                .isFalse();
        assertThat(messageRepository.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(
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
        assertThatThrownBy(() -> eventStore.claimStep(leased, 1, "slack.message.edit"))
                .hasMessageContaining("lease-lost");
    }

    private long event(String state, String payload) {
        return Objects.requireNonNull(jdbcTemplate.queryForObject(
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
        return Objects.requireNonNull(jdbcTemplate.queryForObject(
                "SELECT state || '/' || length(payload) FROM provider_event WHERE id = ?", String.class, id));
    }

    private void handleBlockActions(ObjectNode action) {
        transactions.executeWithoutResult(
                status -> handler.receive(SlackEventFixture.click(workspaceId, action, Instant.now())));
    }

    private UUID seedOwnConversationDm() {
        var main = conversations.findOrCreateMain(workspaceId, meMemberId);
        return conversations
                .bindSlackIdentity(workspaceId, main.getId(), TEAM, OPTING_OUT_SLACK_USER, "D-MY-DM")
                .getId();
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
        jdbcTemplate.update(
                "INSERT INTO slack_message (workspace_id, slack_team_id, slack_channel_id, slack_ts,"
                        + " author_slack_user_id, author_account_id, ingested_at) VALUES (?, ?, ?, ?, ?, ?, now())",
                workspaceId,
                TEAM,
                CHANNEL,
                slackTs,
                authorSlackUserId,
                authorAccountId);
    }

    private void insertUnlinkedMessage(String slackTs, String authorSlackUserId) {
        jdbcTemplate.update(
                "INSERT INTO slack_message (workspace_id, slack_team_id, slack_channel_id, slack_ts,"
                        + " author_slack_user_id, author_account_id, ingested_at) VALUES (?, ?, ?, ?, ?, NULL, now())",
                workspaceId,
                TEAM,
                CHANNEL,
                slackTs,
                authorSlackUserId);
    }

    private long insertThreadWithParticipants(String threadTs, long... members) {
        StringBuilder arr = new StringBuilder("{");
        for (int i = 0; i < members.length; i++) {
            if (i > 0) {
                arr.append(',');
            }
            arr.append(members[i]);
        }
        arr.append('}');
        jdbcTemplate.update(
                "INSERT INTO slack_thread (workspace_id, slack_team_id, slack_channel_id, slack_thread_ts, first_ts,"
                        + " last_ts, message_count, participant_account_ids, created_at) VALUES (?, ?, ?, ?, ?, ?, 1,"
                        + " ?::bigint[], now())",
                workspaceId,
                TEAM,
                CHANNEL,
                threadTs,
                "1700000000.000000",
                "1700000000.000000",
                arr.toString());
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM slack_thread WHERE workspace_id = ? AND slack_channel_id = ? AND slack_thread_ts = ?",
                Long.class,
                workspaceId,
                CHANNEL,
                threadTs);
        assertNotNull(id);
        return id;
    }

    private List<Long> participantIds(long threadId) {
        Long[] ids = jdbcTemplate.queryForObject(
                "SELECT participant_account_ids FROM slack_thread WHERE id = ?",
                (rs, n) -> (Long[]) rs.getArray(1).getArray(),
                threadId);
        return List.of(ids);
    }

    private SlackThreadTestSupport.BoundConversation seedBoundConversation(long threadId, long aboutUserId) {
        return SlackThreadTestSupport.seedBoundConversation(
                reviews,
                assignments,
                reviewItems,
                items,
                practiceResultRepository,
                feedbackRepository,
                feedbackEvidenceRepository,
                workspaceId,
                practice,
                threadId,
                aboutUserId);
    }

    private UUID seedResult(ItemKind artifactKind, long artifactId, long aboutUserId) {
        return SlackThreadTestSupport.seedResult(
                reviews,
                assignments,
                reviewItems,
                items,
                practiceResultRepository,
                workspaceId,
                practice,
                artifactKind,
                artifactId,
                aboutUserId);
    }

    private Practice savePractice(Workspace ws) {
        return SlackThreadTestSupport.newPractice(practiceVersions, ws, "optout-practice");
    }
}
