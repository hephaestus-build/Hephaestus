package de.tum.cit.aet.hephaestus.integration.slack.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.conversation.ConversationContextFence;
import de.tum.cit.aet.hephaestus.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.core.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.core.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.consumer.ProviderEventStore;
import de.tum.cit.aet.hephaestus.integration.core.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.integration.core.handler.EventPayloadDeserializer;
import de.tum.cit.aet.hephaestus.integration.core.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.integration.slack.SlackProperties;
import de.tum.cit.aet.hephaestus.integration.slack.credentials.SlackCredentialProvider;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackChannelConsentEventRepository;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.integration.slack.events.SlackChannelConsentGate;
import de.tum.cit.aet.hephaestus.integration.slack.events.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.integration.slack.events.SlackIngestService;
import de.tum.cit.aet.hephaestus.integration.slack.events.SlackParticipantConsentGate;
import de.tum.cit.aet.hephaestus.integration.slack.events.SlackWorkspaceResolver;
import de.tum.cit.aet.hephaestus.integration.slack.identity.SlackRosterIdentityResolver;
import de.tum.cit.aet.hephaestus.integration.slack.messaging.SlackMembershipUnavailableException;
import de.tum.cit.aet.hephaestus.integration.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.integration.slack.messaging.SlackRateLimitTracker;
import de.tum.cit.aet.hephaestus.integration.slack.metrics.SlackMetrics;
import de.tum.cit.aet.hephaestus.practices.spi.ConversationFeedbackErasure;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ProviderEvents;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspace.spi.MembershipRoster;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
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
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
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
    private PlatformTransactionManager transactionManager;

    @Autowired
    private SlackMessageRepository messages;

    @Autowired
    private SlackThreadRepository threads;

    @Autowired
    private SlackMonitoredChannelRepository channels;

    @Autowired
    private SlackParticipantConsentRepository participantConsent;

    @Autowired
    private ConversationFeedbackErasure conversationFeedbackErasure;

    @Autowired
    private ConversationContextFence contextFence;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private IdentityProviderRepository identityProviders;

    @Autowired
    private GitProviderRegistry providers;

    @Autowired
    private PeopleRegistry people;

    @Autowired
    private MembershipRoster memberships;

    @Autowired
    private PersonProcessingSuppression suppression;

    @Autowired
    private JdbcTemplate jdbc;

    private final SlackMessageService slack = mock(SlackMessageService.class);

    /** Whether a transaction was open when the ingest asked Slack for a name. */
    private final List<Boolean> transactionOpenAtLookup = new CopyOnWriteArrayList<>();

    private final String team = "T" + UUID.randomUUID().toString().substring(0, 8);
    private final String channel = "C" + UUID.randomUUID().toString().substring(0, 8);
    private long workspaceId;

    @BeforeEach
    void channelAndHandler() {
        workspaceId = workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("slack-outside-" + UUID.randomUUID()))
                .getId();
        var monitored = new SlackMonitoredChannel();
        monitored.setWorkspaceId(workspaceId);
        monitored.setSlackTeamId(team);
        monitored.setSlackChannelId(channel);
        monitored.setConsentState(SlackMonitoredChannel.ConsentState.ACTIVE);
        monitored.setConsentAnnouncedAt(Instant.ofEpochSecond(1));
        monitored.setIngestAfter(Instant.ofEpochSecond(1));
        channels.save(monitored);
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
        SlackWorkspaceResolver workspaceResolver = mock(SlackWorkspaceResolver.class);
        when(workspaceResolver.resolveWorkspaceId(team)).thenReturn(Optional.of(workspaceId));
        var ingest = new SlackIngestService(
                workspaceResolver,
                channels,
                new SlackChannelConsentGate(channels),
                new SlackParticipantConsentGate(participantConsent),
                messages,
                threads,
                new SlackRosterIdentityResolver(providers, people, memberships, gateway, suppression),
                new SlackChannelErasure(
                        mock(ProviderEventStore.class),
                        threads,
                        channels,
                        mock(SlackChannelConsentEventRepository.class),
                        conversationFeedbackErasure,
                        messages,
                        mock(ConversationEntryService.class),
                        contextFence,
                        event -> {},
                        (kind, refs) -> {}),
                true,
                new TransactionTemplate(transactionManager),
                (kind, refs) -> {});
        return new SlackChannelMessageHandler(
                ingest,
                new EventPayloadDeserializer(JsonMapper.builder().build()),
                new TransactionTemplate(transactionManager));
    }

    @ParameterizedTest
    @CsvSource({"true, false, 0", "false, true, 0", "false, false, 1", ", false, 0"})
    void shouldRosterAndStoreChannelMessagesOnlyForFullMembers(
            @Nullable Boolean restricted, boolean ultraRestricted, int expected) throws IOException {
        String name = "Sender " + team;
        var meters = new SimpleMeterRegistry();
        try (var api = new MockWebServer()) {
            api.start();
            api.enqueue(new MockResponse.Builder()
                    .addHeader("Content-Type", "application/json")
                    .body("""
                            {"ok":true,"user":{"id":"U3","team_id":"%s","is_restricted":%s,"is_ultra_restricted":%s,
                            "is_bot":false,"is_app_user":false,"deleted":false,"profile":{"display_name":"%s"}}}
                            """.formatted(team, restricted, ultraRestricted, name))
                    .build());
            var credentials = mock(SlackCredentialProvider.class);
            when(credentials.resolve(new IntegrationRef(IntegrationKind.SLACK, workspaceId, null)))
                    .thenReturn(Optional.of(new BearerToken("xoxb-test-" + team, null)));
            var gateway = new SlackMessageService(
                    credentials,
                    new SlackRateLimitTracker(meters),
                    new OutboundEgressGuard(() -> false, () -> false),
                    new SlackMetrics(meters),
                    new SlackProperties(api.url("/").toString()));
            String payload = """
                    {"team_id":"%s","event":{"type":"message","channel":"%s","ts":"700.1","user":"U3","text":"hi"}}
                    """.formatted(team, channel);

            var event = ProviderEvents.event(
                    "slack." + team + "." + channel + ".message", payload.getBytes(StandardCharsets.UTF_8));
            try (gateway) {
                var handler = handler(gateway);
                if (restricted == null) {
                    assertThatThrownBy(() -> handler.onMessage(event))
                            .isInstanceOf(SlackMembershipUnavailableException.class);
                } else {
                    handler.onMessage(event);
                }
            }

            assertThat(api.getRequestCount()).isOne();
        } finally {
            meters.close();
        }
        assertThat(jdbc.queryForMap("""
                SELECT (SELECT count(*) FROM account WHERE display_name = ?) AS accounts,
                       (SELECT count(*) FROM identity WHERE team_key = ? AND provider_user_key = 'U3') AS identities,
                       (SELECT count(*) FROM membership WHERE workspace_id = ?) AS memberships,
                       (SELECT count(*) FROM slack_message WHERE workspace_id = ? AND slack_channel_id = ?) AS messages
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

        handler(slack)
                .onMessage(ProviderEvents.event(
                        "slack." + team + "." + channel + ".message", payload.getBytes(StandardCharsets.UTF_8)));

        assertThat(transactionOpenAtLookup).containsExactly(false);
        assertThat(jdbc.queryForObject("""
                        SELECT author_account_id IS NOT NULL FROM slack_message
                        WHERE workspace_id = ? AND slack_channel_id = ? AND slack_ts = ?
                        """, Boolean.class, workspaceId, channel, "500.1"))
                .isTrue();
    }

    @Test
    void shouldStoreNothingWhenTheAuthorOptsOutWhileSlackAnswers() {
        when(slack.humanDisplayName(workspaceId, team, "U2")).thenAnswer(invocation -> {
            participantConsent.decide(workspaceId, "U2", true, Instant.now());
            return Optional.of("Grace");
        });
        String payload = """
                {"team_id":"%s","event":{"type":"message","channel":"%s","ts":"600.1","user":"U2","text":"bye"}}
                """.formatted(team, channel);

        handler(slack)
                .onMessage(ProviderEvents.event(
                        "slack." + team + "." + channel + ".message", payload.getBytes(StandardCharsets.UTF_8)));

        assertThat(messages.existsByWorkspaceIdAndSlackChannelIdAndSlackTs(workspaceId, channel, "600.1"))
                .isFalse();
    }
}
