package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeam;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.MessageHistory;
import de.tum.cit.aet.hephaestus.context.connections.connection.RecordedConnections.StoredTeam;
import de.tum.cit.aet.hephaestus.context.connections.inbox.StoredEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.context.evidence.ConversationCopies;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackSubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.client.LocalSlack;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.LocalSlackMessages;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMembershipUnavailableException;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackChannelConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.consent.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelLocks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelMembers;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.identity.SlackRosterIdentityResolver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelContent;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackThreadRemoval;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackIngestService;
import de.tum.cit.aet.hephaestus.context.sync.inbox.InboxArrivals;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventStore;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MembershipRoster;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * A Slack message asks Slack for its author's name with no transaction open, then stores the message. Slack's
 * {@code users.info} can wait out a rate limit, and a transaction open across it would hold a pooled connection.
 */
@DisplayName("Slack ingest outside transactions")
class SlackIngestOutsideTransactionsIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private WorkspaceLocks workspaceLocks;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private SlackMessageRepository messages;

    @Autowired
    private SlackThreadRepository threads;

    @Autowired
    private SlackThreadRemoval threadRemoval;

    @Autowired
    private SlackMonitoredChannelRepository channels;

    @Autowired
    private SlackParticipantConsentRepository participantConsent;

    private SlackMessageRepository messagesRows;
    private SlackMonitoredChannelRepository channelsRows;
    private SlackParticipantConsentRepository participantConsentRows;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void repositories(
            FixtureSql fixtures,
            SlackMessageRepository messages,
            SlackMonitoredChannelRepository channels,
            SlackParticipantConsentRepository participantConsent) {
        messagesRows = fixtures.asWorkspaceCaller(messages);
        channelsRows = fixtures.asWorkspaceCaller(channels);
        participantConsentRows = fixtures.asWorkspaceCaller(participantConsent);
    }

    @Autowired
    private List<ItemErasure> modules;

    @Autowired
    private ConversationContextLocks contextFence;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private IdentityProviderRepository identityProviders;

    @Autowired
    private GitProviderRegistry providers;

    @Autowired
    private MembershipRoster memberships;

    @Autowired
    private Removals removals;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private StoredEvents providerEvents;

    @Autowired
    private ProviderEventStore eventStore;

    private final SlackMessageService slack = mock(SlackMessageService.class);

    /** Whether a transaction was open when the ingest asked Slack for a name. */
    private final List<Boolean> transactionOpenAtLookup = new CopyOnWriteArrayList<>();

    private final String team = "T" + UUID.randomUUID().toString().substring(0, 8);
    private final String channel = "C" + UUID.randomUUID().toString().substring(0, 8);

    @Autowired
    private ConnectionRepository connectionRepository;

    private MessageTeam source;
    private long workspaceId;

    @BeforeEach
    void channelAndHandler() {
        workspaceId = workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("slack-outside-" + UUID.randomUUID()))
                .getId();
        var monitored = new SlackMonitoredChannel();
        monitored.setWorkspaceId(workspaceId);
        monitored.setServerId(WorkFixtures.slackServer(workspaceId));
        source = SlackThreadTestSupport.connect(connectionRepository, workspaceId, team);
        monitored.setConnectionId(source.connection().connectionId());
        monitored.setSlackTeamId(team);
        monitored.setSlackChannelId(channel);
        monitored.setConsentState(SlackMonitoredChannel.ConsentState.ACTIVE);
        monitored.setConsentAnnouncedAt(Instant.ofEpochSecond(1));
        monitored.setIngestAfter(Instant.ofEpochSecond(1));
        channelsRows.save(monitored);
        if (identityProviders
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .isEmpty()) {
            identityProviders.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com"));
        }

        when(slack.humanDisplayName(workspaceId, team, "U1")).thenAnswer(invocation -> {
            transactionOpenAtLookup.add(TransactionSynchronizationManager.isActualTransactionActive());
            return Optional.of("Ada");
        });
    }

    /** The inbox handler over the real ingest, consent gates and identity resolver; only Slack itself is scripted. */
    private SlackChannelMessageHandler handler(SlackMessageService gateway) {
        MessageTeams teams = mock(MessageTeams.class);
        MessageHistory history = mock(MessageHistory.class);
        when(teams.findActive(workspaceId)).thenReturn(Optional.of(source));
        when(history.findStored(workspaceId))
                .thenReturn(
                        List.of(new StoredTeam(workspaceId, source.connection().connectionId(), team, null, false)));
        var ingest = new SlackIngestService(
                history,
                workspaceLocks,
                channels,
                new SlackChannelConsentGate(teams, channels),
                new SlackParticipantConsentGate(participantConsent, providers, removals),
                messages,
                threads,
                new SlackRosterIdentityResolver(providers, memberships, gateway, removals),
                new SlackChannelErasure(
                        new SlackChannelLocks(workspaceLocks, channels),
                        providerEvents,
                        channels,
                        mock(SlackChannelConsentEventRepository.class),
                        new SlackChannelContent(
                                threads, threadRemoval, modules, messages, mock(SlackChannelMembers.class)),
                        contextFence,
                        mock(ConversationCopies.class),
                        event -> {},
                        (kind, refs) -> {}),
                true,
                new TransactionTemplate(transactionManager),
                (kind, refs) -> {});
        var transactions = new TransactionInterceptor();
        transactions.setTransactionManager(transactionManager);
        transactions.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        var proxy = new ProxyFactory(ingest);
        proxy.addAdvice(transactions);
        return new SlackChannelMessageHandler((SlackIngestService) proxy.getProxy(), mock(SlackQuestions.class));
    }

    @ParameterizedTest
    @CsvSource({"true, false, 0", "false, true, 0", "false, false, 1", ", false, 0"})
    void shouldRosterAndStoreChannelMessagesOnlyForFullMembers(
            @Nullable Boolean restricted, boolean ultraRestricted, int expected) throws IOException {
        String name = "Sender " + team;
        try (var api = new MockWebServer()) {
            api.start();
            api.enqueue(new MockResponse.Builder()
                    .addHeader("Content-Type", "application/json")
                    .body("""
                        {"ok":true,"user":{"id":"U3","team_id":"%s","is_restricted":%s,"is_ultra_restricted":%s,
                        "is_bot":false,"is_app_user":false,"deleted":false,"profile":{"display_name":"%s"}}}
                        """.formatted(team, restricted, ultraRestricted, name))
                    .build());
            var grants = LocalSlack.grants(() -> "xoxb-test-" + team);
            var gateway = new LocalSlackMessages(grants, LocalSlack.calls(api, grants));
            String payload = """
                {"team_id":"%s","event":{"type":"message","channel":"%s","ts":"700.1","user":"U3","text":"hi"}}
                """.formatted(team, channel);

            var event = JsonMapper.shared().readTree(payload);
            try (gateway) {
                var handler = handler(gateway);
                if (restricted == null) {
                    assertThatThrownBy(() ->
                                    handleOn(workspaceId, source.connection().connectionId(), handler, event))
                            .isInstanceOf(SlackMembershipUnavailableException.class);
                } else {
                    handleOn(workspaceId, source.connection().connectionId(), handler, event);
                }
            }

            assertThat(api.getRequestCount()).isOne();
        }
        assertThat(jdbc.queryForMap("""
            SELECT (SELECT count(*) FROM account WHERE display_name = ?) AS accounts,
                   (SELECT count(*) FROM identity WHERE provider_team_id = ? AND provider_user_key = 'U3') AS identities,
                   (SELECT count(*) FROM membership WHERE workspace_id = ?) AS memberships,
                   (SELECT count(*) FROM slack.message WHERE workspace_id = ? AND slack_channel_id = ?) AS messages
            """, name, team, workspaceId, workspaceId, channel))
                .containsEntry("accounts", (long) expected)
                .containsEntry("identities", (long) expected)
                .containsEntry("memberships", (long) expected)
                .containsEntry("messages", (long) expected);
    }

    @Test
    void shouldAskSlackForTheAuthorWithNoTransactionOpenAndStoreTheMessage() {
        String payload = """
            {"team_id":"%s","event":{"type":"message","channel":"%s","ts":"500.1","user":"U1","text":"hi"}}
            """.formatted(team, channel);

        handleOn(
                workspaceId,
                source.connection().connectionId(),
                handler(slack),
                JsonMapper.shared().readTree(payload));

        assertThat(transactionOpenAtLookup).containsExactly(false);
        assertThat(jdbc.queryForObject("""
            SELECT author_account_id IS NOT NULL FROM slack.message
            WHERE workspace_id = ? AND slack_channel_id = ? AND slack_ts = ?
            """, Boolean.class, workspaceId, channel, "500.1"))
                .isTrue();
    }

    @Test
    void shouldStoreNothingWhenTheAuthorOptsOutWhileSlackAnswers() {
        when(slack.humanDisplayName(workspaceId, team, "U2")).thenAnswer(invocation -> {
            transactionOpenAtLookup.add(TransactionSynchronizationManager.isActualTransactionActive());
            participantConsentRows.decide(workspaceId, team, "U2", true, Instant.now());
            return Optional.of("Grace");
        });
        String payload = """
            {"team_id":"%s","event":{"type":"message","channel":"%s","ts":"600.1","user":"U2","text":"bye"}}
            """.formatted(team, channel);

        handleOn(
                workspaceId,
                source.connection().connectionId(),
                handler(slack),
                JsonMapper.shared().readTree(payload));

        assertThat(transactionOpenAtLookup).containsExactly(false);
        assertThat(messagesRows.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, channel, "600.1"))
                .isFalse();
    }

    @Test
    void shouldEndOnlyTheWaitingEventsOfAMessageThatIsDeleted() {
        long message = stored("\"ts\":\"800.1\",\"user\":\"U1\",\"text\":\"private\"");
        long edit =
                stored("\"subtype\":\"message_changed\",\"ts\":\"800.5\",\"message\":{\"ts\":\"800.1\",\"user\":\"U1\","
                        + "\"text\":\"changed\",\"edited\":{\"ts\":\"800.5\"}}");
        long other = stored("\"ts\":\"800.2\",\"user\":\"U1\",\"text\":\"stays\"");

        var deletion = JsonMapper.shared()
                .readTree(envelope("\"subtype\":\"message_deleted\",\"ts\":\"800.9\",\"deleted_ts\":\"800.1\""));
        handleOn(workspaceId, source.connection().connectionId(), handler(slack), deletion);

        assertThat(stateAndSize(message)).isEqualTo("DONE/0");
        assertThat(stateAndSize(edit)).isEqualTo("DONE/0");
        assertThat(stateAndSize(other)).startsWith("QUEUED/").isNotEqualTo("QUEUED/0");
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM slack.message WHERE workspace_id = ? AND text IS NOT NULL",
                        Long.class,
                        workspaceId))
                .isZero();
    }

    private byte[] envelope(String event) {
        return "{\"team_id\":\"%s\",\"event\":{\"type\":\"message\",\"channel\":\"%s\",%s}}"
                .formatted(team, channel, event)
                .getBytes(StandardCharsets.UTF_8);
    }

    private long stored(String event) {
        byte[] payload = envelope(event);
        var verified = new SlackSubjectKeyDeriver()
                .read(UUID.randomUUID(), JsonMapper.builder().build().readTree(payload));
        String delivery = "slack-" + UUID.randomUUID();
        eventStore.store(List.of(new InboxArrivals.Arrival(
                workspaceId,
                IntegrationKind.SLACK,
                verified.subject(),
                delivery,
                verified.onlyRemoves(),
                ProviderEvents.details(verified.about().toArray(String[]::new)),
                payload)));
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT id FROM provider_event WHERE delivery_key = ?", Long.class, delivery));
    }

    private String stateAndSize(long event) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT state || '/' || octet_length(payload) FROM provider_event WHERE id = ?", String.class, event));
    }
}
