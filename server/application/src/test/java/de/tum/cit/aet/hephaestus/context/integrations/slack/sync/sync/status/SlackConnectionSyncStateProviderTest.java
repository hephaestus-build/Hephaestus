package de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync.status;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ConnectionSyncDetails;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResourceState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackCalls;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackTs;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.sync.SlackSyncProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

@Tag("unit")
class SlackConnectionSyncStateProviderTest extends BaseUnitTest {

    private static final long WS = 11L;
    private static final long CONNECTION_ID = 3L;
    private static final WorkspaceConnectionRef REF =
            new WorkspaceConnectionRef(IntegrationKind.SLACK, WS, "T123", CONNECTION_ID);
    private static final Clock NOON = Clock.fixed(Instant.parse("2026-07-01T12:00:00Z"), ZoneOffset.UTC);

    /** {@code localTime} in the zone the server schedules in. */
    private static Instant scheduled(String localTime) {
        return LocalDateTime.parse(localTime).atZone(ZoneId.systemDefault()).toInstant();
    }

    @Mock
    private SlackMonitoredChannelRepository monitoredChannelRepository;

    @Mock
    private SlackMessageRepository messageRepository;

    @Mock
    private SlackCalls calls;

    private SlackConnectionSyncStateProvider provider;

    private SlackConnectionSyncStateProvider providerWith(String cron, Clock clock) {
        return new SlackConnectionSyncStateProvider(
                monitoredChannelRepository,
                messageRepository,
                new SlackSyncProperties(cron, 10, 15, Duration.ZERO, true, 5, true, 10),
                calls,
                clock);
    }

    private SlackConnectionSyncStateProvider providerWith(String cron) {
        return providerWith(cron, NOON);
    }

    @BeforeEach
    void setUp() {
        provider = providerWith("0 0 4 * * *");
    }

    /**
     * Slack must report {@code webhookRegistered = null} — "not tracked" — and never a TRUE derived from the
     * connection being ACTIVE. Slack's Events API subscription is declared once in the app manifest at the
     * app level, so no per-installation subscription id exists to observe (contrast GitHub's App install,
     * GitLab's stored webhook id, Outline's stored subscription id). Reading TRUE off an ACTIVE connection
     * would restate "the install exists" in a column the admin reads as "deliveries are wired up".
     */
    @Test
    void describe_webhookRegisteredIsNull_becauseSlackSubscriptionStateIsNotObservable() {
        ConnectionSyncDetails details = provider.describe(REF, CONNECTION_ID);

        assertThat(details.webhookRegistered()).isNull();
        assertThat(details.rateLimit()).isNull();
        assertThat(details.backfill()).isNull();
        assertThat(details.vendorHealthDegraded()).isFalse();
    }

    @Test
    void shouldShowTheLatestWaitOfTheTeamAndNoQuota() {
        var limit = RateLimitSnapshot.observed(
                null, null, null, NOON.instant(), NOON.instant().plusSeconds(60), NOON.instant());
        when(calls.latestLimit("T123")).thenReturn(Optional.of(limit));

        assertThat(provider.describe(REF, CONNECTION_ID).rateLimit()).isEqualTo(limit);
    }

    @Test
    void describe_nextScheduledSyncAt_isTheCronsNextRunAfterTheClock() {
        Clock clock = Clock.fixed(scheduled("2026-10-24T04:34"), ZoneOffset.UTC);

        Instant next =
                providerWith("0 0 4 * * *", clock).describe(REF, CONNECTION_ID).nextScheduledSyncAt();

        assertThat(next).isEqualTo(scheduled("2026-10-25T04:00"));
    }

    @Test
    void describe_invalidCron_yieldsNullNextScheduledSyncAt() {
        provider = providerWith("not a cron");

        assertThat(provider.describe(REF, CONNECTION_ID).nextScheduledSyncAt()).isNull();
    }

    @Test
    void resources_mapsEachMonitoredChannelAndConvertsTheSlackTsWatermark() {
        Instant syncedAt = Instant.now().minus(Duration.ofHours(2)).truncatedTo(ChronoUnit.SECONDS);
        SlackMonitoredChannel channel = new SlackMonitoredChannel();
        channel.setId(101L);
        channel.setWorkspaceId(WS);
        channel.setSlackTeamId("T123");
        channel.setSlackChannelId("C1");
        channel.setChannelName("general");
        channel.setConsentState(ConsentState.ACTIVE);
        channel.setLastHistorySyncedTs(SlackTs.ofInstant(syncedAt));
        channel.setLastSyncError("History sync failed (SlackApiException)");

        when(monitoredChannelRepository.findByWorkspaceIdAndConsentStateNot(WS, ConsentState.REVOKED))
                .thenReturn(List.of(channel));
        var messages = mock(SlackMessageRepository.ChannelMessages.class);
        when(messages.getChannelId()).thenReturn("C1");
        when(messages.getMessages()).thenReturn(12L);
        when(messageRepository.countByChannel(WS, "T123")).thenReturn(List.of(messages));

        List<SyncResourceState> resources = provider.resources(REF, CONNECTION_ID);

        assertThat(resources).hasSize(1);
        SyncResourceState resource = resources.get(0);
        assertThat(resource.id()).isEqualTo("101");
        assertThat(resource.externalId()).isEqualTo("C1");
        assertThat(resource.name()).isEqualTo("general");
        assertThat(resource.type()).isEqualTo(SyncResourceState.Type.CHANNEL);
        assertThat(resource.state()).isEqualTo("ACTIVE");
        assertThat(resource.lastSyncedAt()).isEqualTo(syncedAt);
        assertThat(resource.itemCount()).isEqualTo(12L);
        assertThat(resource.counts())
                .singleElement()
                .satisfies(count -> assertThat(count.count()).isEqualTo(12L));
        assertThat(resource.upstreamCount()).isNull();
        assertThat(resource.lastError()).isEqualTo("History sync failed (SlackApiException)");
    }

    @Test
    void resources_channelWithoutADisplayName_fallsBackToTheSlackChannelId() {
        SlackMonitoredChannel channel = new SlackMonitoredChannel();
        channel.setId(102L);
        channel.setWorkspaceId(WS);
        channel.setSlackTeamId("T123");
        channel.setSlackChannelId("C2");
        channel.setConsentState(ConsentState.PENDING);

        when(monitoredChannelRepository.findByWorkspaceIdAndConsentStateNot(WS, ConsentState.REVOKED))
                .thenReturn(List.of(channel));

        List<SyncResourceState> resources = provider.resources(REF, CONNECTION_ID);

        assertThat(resources.get(0).name()).isEqualTo("C2");
        assertThat(resources.get(0).state()).isEqualTo("PENDING");
        assertThat(resources.get(0).lastSyncedAt()).isNull();
        assertThat(resources.get(0).itemCount()).isZero();
    }
}
