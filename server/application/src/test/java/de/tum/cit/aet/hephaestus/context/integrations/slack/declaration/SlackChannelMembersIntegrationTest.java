package de.tum.cit.aet.hephaestus.context.integrations.slack.declaration;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.signin.auth.AccountService;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.slack.access.events.SlackParticipantConsentService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackChannelLocks;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.lifecycle.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackChannelMemberService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.events.SlackLinkedPeople;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RestoredSlackParticipants;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Who stays in the stored list of a channel's members. Slack's answer is given, so no test asks Slack. */
class SlackChannelMembersIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String CHANNEL = "C1";
    private static final String TWIN = "C2";

    private SlackChannelMemberService members;

    @Autowired
    private SlackLinkedPeople people;

    private SlackParticipantConsentService choices;

    private RestoredSlackParticipants recovery;

    private SlackChannelErasure erasure;

    @Autowired
    private AccountService accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private ConnectionRepository connections;

    private SlackMonitoredChannelRepository channels;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void repositories(
            FixtureSql fixtures,
            SlackMonitoredChannelRepository channels,
            SlackChannelMemberService members,
            SlackParticipantConsentService choices,
            RestoredSlackParticipants recovery,
            SlackChannelErasure erasure) {
        this.channels = fixtures.asWorkspaceCaller(channels);
        this.members = fixtures.asWorkspaceCaller(members);
        this.choices = fixtures.asWorkspaceCaller(choices);
        this.recovery = fixtures.asWorkspaceCaller(recovery);
        this.erasure = fixtures.asWorkspaceCaller(erasure);
    }

    @Autowired
    private SlackChannelLocks locks;

    @Autowired
    private TransactionTemplate transactions;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
    private long workspace;
    private long source;
    private String team;
    private long ada;
    private long adaLink;

    @BeforeEach
    void connect() {
        var admin = persistUser("testuser");
        workspace = createWorkspace("launch", "Launch", "launch", AccountType.ORG, admin)
                .getId();
        team = "T"
                + UUID.randomUUID().toString().replace("-", "").substring(0, 20).toUpperCase(Locale.ROOT);
        var connection = ConnectionFixtures.slack(workspace, new SlackConfig(team, "UBOT", null, "Slack"));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        source = Objects.requireNonNull(connections.saveAndFlush(connection).getId());
        for (String id : List.of(CHANNEL, TWIN)) {
            var channel = new SlackMonitoredChannel();
            channel.setWorkspaceId(workspace);
            channel.setServerId(WorkFixtures.slackServer(workspace));
            channel.setConnectionId(source);
            channel.setSlackTeamId(team);
            channel.setSlackChannelId(id);
            channel.setConsentState(ConsentState.ACTIVE);
            channel.setIngestAfter(Instant.EPOCH);
            channels.saveAndFlush(channel);
        }
        ada = accountId(admin);
        adaLink = link(ada, "UADA");
        link(Objects.requireNonNull(persistAccount("personal").getId()), "UBOB");
    }

    @Test
    void shouldKeepEachMemberAlsoWithoutAnAccountAndOnlyInAnActiveChannel() {
        change(CHANNEL, channel -> channel.setConsentState(ConsentState.ACTIVATING));
        read(CHANNEL, Instant.now(), "UADA");
        assertThat(stored(CHANNEL)).isEmpty();
        assertThat(channel(CHANNEL).getMembersReadAt()).isNull();

        change(CHANNEL, channel -> channel.setConsentState(ConsentState.ACTIVE));
        read(CHANNEL, Instant.now(), "UADA", "UBOB", "UNOACCOUNT");
        assertThat(stored(CHANNEL)).containsExactly("UADA", "UBOB", "UNOACCOUNT");

        read(CHANNEL, Instant.now(), "UBOB");
        assertThat(stored(CHANNEL)).containsExactly("UBOB");
    }

    @Test
    void shouldNotBringBackAPersonWhoLeft() {
        Instant before = Instant.now();
        read(CHANNEL, before, "UADA", "UBOB");

        members.onLeft(new Receiver(workspace, source), team, event("UADA", null));
        assertThat(stored(CHANNEL)).containsExactly("UBOB");

        // A page that Slack gave before she left, and the event of her earlier join, both arrive now.
        read(CHANNEL, before, "UADA", "UBOB");
        members.onJoined(workspace, team, event("UADA", before));
        assertThat(stored(CHANNEL)).containsExactly("UBOB");

        members.onJoined(workspace, team, event("UADA", Instant.now().plusSeconds(5)));
        assertThat(stored(CHANNEL)).containsExactly("UADA", "UBOB");
    }

    @Test
    void shouldNotShowOnePersonAsTheWholeChannelBeforeTheFirstRead() {
        members.onJoined(workspace, team, event("UADA", Instant.now()));

        assertThat(stored(CHANNEL)).isEmpty();
    }

    @Test
    void shouldForgetAPersonInEveryChannelWhenTheyOptOutAndNotStoreThemAgain() {
        read(CHANNEL, Instant.now(), "UADA", "UBOB");
        read(TWIN, Instant.now(), "UADA");

        choices.recordChannelMessageOptOut(workspace, team, List.of("UADA"), ada, Instant.now());

        assertThat(stored(CHANNEL)).containsExactly("UBOB");
        assertThat(stored(TWIN)).isEmpty();
        read(CHANNEL, Instant.now(), "UADA", "UBOB");
        members.onJoined(workspace, team, event("UADA", Instant.now().plusSeconds(5)));
        assertThat(stored(CHANNEL)).containsExactly("UBOB");
    }

    @Test
    void shouldForgetAPersonAgainAfterARestoreHoweverOftenItRuns() {
        read(CHANNEL, Instant.now(), "UADA", "UBOB");
        Instant decided = Instant.now();

        recovery.withdrawAgain(workspace, team, "UADA", decided);
        recovery.withdrawAgain(workspace, team, "UADA", decided);

        assertThat(stored(CHANNEL)).containsExactly("UBOB");
    }

    @Test
    void shouldForgetAPersonWhoUnlinksSlackUntilTheNextRead() {
        read(CHANNEL, Instant.now(), "UADA", "UBOB");

        accounts.unlinkIdentity(ada, adaLink);

        assertThat(stored(CHANNEL)).containsExactly("UBOB");
        // Slack still lists them in the channel, so the next read stores them as a member without an account.
        read(CHANNEL, Instant.now(), "UADA", "UBOB");
        assertThat(stored(CHANNEL)).containsExactly("UADA", "UBOB");
    }

    @Test
    void shouldForgetAPersonWhoEndedMoreLinksThanOneBindingHolds() {
        read(CHANNEL, Instant.now(), "UADA", "UBOB");
        for (int old = 0; old < 40; old++) {
            identities.saveAndFlush(identity(ada, "UOLD" + old, Instant.EPOCH));
        }

        accounts.unlinkIdentity(ada, adaLink);

        assertThat(stored(CHANNEL)).containsExactly("UBOB");
    }

    @Test
    void shouldEndTheProofWithAPauseAndTheListWithTheErasureOfTheChannel() {
        read(CHANNEL, Instant.now(), "UADA");
        assertThat(channel(CHANNEL).getMembersReadAt()).isNotNull();
        change(CHANNEL, channel -> channel.setConsentState(ConsentState.PAUSED));
        change(CHANNEL, channel -> channel.setConsentState(ConsentState.ACTIVE));
        assertThat(channel(CHANNEL).getMembersReadAt()).isNull();

        Instant erased = Instant.now();
        erasure.erase(workspace, CHANNEL, erased, EventSteps.untracked());
        assertThat(stored(CHANNEL)).isEmpty();
        // The restored list is erased again.
        owner.update(
                "INSERT INTO slack.channel_member SELECT workspace_id, connection_id, slack_team_id, slack_channel_id,"
                        + " 'UADA' FROM slack.channel WHERE workspace_id=? AND slack_channel_id=?",
                workspace,
                CHANNEL);
        erasure.replay(workspace, CHANNEL, erased, erased, false);
        assertThat(stored(CHANNEL)).isEmpty();
    }

    /** As the sync does: it locks the linked people and stores each person whom Slack lists. */
    private void read(String channelId, Instant askedAt, String... found) {
        fixtureSql.transactionsOf(workspace).executeWithoutResult(status -> {
            people.hold(team, List.of(found));
            members.store(locks.hold(workspace, channelId).orElseThrow(), List.of(found), askedAt, false);
        });
    }

    private void change(String channelId, Consumer<SlackMonitoredChannel> change) {
        fixtureSql
                .transactionsOf(workspace)
                .executeWithoutResult(
                        status -> change.accept(locks.hold(workspace, channelId).orElseThrow()));
    }

    private SlackMonitoredChannel channel(String channelId) {
        return channels.findByWorkspaceIdAndSlackChannelId(workspace, channelId).orElseThrow();
    }

    /** Read as the owner of the table, so a policy cannot make a kept row look deleted. */
    private List<@Nullable String> stored(String channelId) {
        return owner.queryForList(
                "SELECT slack_user_id FROM slack.channel_member WHERE workspace_id=? AND slack_channel_id=? ORDER BY 1",
                String.class,
                workspace,
                channelId);
    }

    private static JsonNode event(String user, @Nullable Instant at) {
        var event = JsonMapper.builder()
                .build()
                .createObjectNode()
                .put("user", user)
                .put("channel", CHANNEL);
        if (at != null) event.put("event_ts", "%d.%06d".formatted(at.getEpochSecond(), at.getNano() / 1000));
        return event;
    }

    private long link(long account, String subject) {
        return Objects.requireNonNull(
                identities.saveAndFlush(identity(account, subject, null)).getId());
    }

    private Identity identity(long account, String subject, @Nullable Instant ended) {
        var provider = gitProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() -> gitProviderRepository.saveAndFlush(
                        new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        var identity = new Identity();
        identity.setAccount(accountRepository.getReferenceById(account));
        identity.setServerId(Objects.requireNonNull(provider.getId()));
        identity.setProviderUserKey(subject);
        identity.setProviderTeamId(team);
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identity.setDisabledAt(ended);
        return identity;
    }
}
