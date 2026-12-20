package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.core.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.mentor.spi.Admission;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressEnvelope;
import de.tum.cit.aet.hephaestus.mentor.spi.IngressKind;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MessageRef;
import de.tum.cit.aet.hephaestus.mentor.spi.Producer;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderEventKey;
import de.tum.cit.aet.hephaestus.mentor.spi.RequestRef;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.mentor.spi.VerifiedActor;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Each mentor read proves its concrete audience (#4906). A reader outside the audience is refused at capture, so no
 * request opens and no attempt reaches a model. A stamp captured before the reader left the audience fails the recheck
 * that the dispatch fence runs before every model call, so the old admission reaches no provider input either. The
 * Slack rows go through the server's own intake, so a refused reader leaves an event with no request.
 */
class MentorAudienceProofIntegrationTest extends BaseIntegrationTest {
    private static final Audience APP = new Audience(Transport.APP, null, "thread-1", null);

    @Autowired
    private MentorAuthorization authorization;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private MentorIntake intake;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private ConnectionService connectionService;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
    private final String suffix =
            UUID.randomUUID().toString().replace("-", "").substring(0, 12).toUpperCase(Locale.ROOT);
    private final AtomicInteger events = new AtomicInteger();
    private long account;
    private Workspace home;
    private Workspace other;

    @BeforeEach
    void setUp() {
        account = account("Mentor asker", Account.AppRole.USER);
        home = workspace("home");
        other = workspace("other");
        memberships.createMembership(home, account, WorkspaceRole.MEMBER);
    }

    /** Another workspace: the person is no member there, and a stamp cannot be carried over to it. */
    @Test
    void shouldRefuseAReaderInAnotherWorkspace() {
        ScopeStamp atHome = capture(account, id(home)).orElseThrow();
        long otherGeneration = workspaces.findAuthorityGeneration(id(other)).orElseThrow();
        var carried = new ScopeStamp(
                atHome.accountId(),
                atHome.accountGeneration(),
                atHome.readerEpoch(),
                atHome.consentEpoch(),
                new AuthorityScope.Workspace(id(other), otherGeneration));

        assertThat(capture(account, id(other))).isEmpty();
        assertThat(current(carried)).isFalse();
        assertThat(current(atHome)).isTrue();
    }

    /** A membership that ended: capture refuses, the earlier stamp fails, and a rejoin does not revive it. */
    @Test
    void shouldRefuseAReaderWhoseMembershipIsStale() {
        ScopeStamp before = capture(account, id(home)).orElseThrow();

        memberships.leave(id(home), account);

        assertThat(capture(account, id(home))).isEmpty();
        assertThat(current(before)).isFalse();

        memberships.createMembership(workspaces.findById(id(home)).orElseThrow(), account, WorkspaceRole.MEMBER);
        assertThat(current(before)).as("a rejoin does not revive it").isFalse();
        assertThat(current(capture(account, id(home)).orElseThrow())).isTrue();
    }

    /**
     * A guest: an instance admin opens any active workspace by elevation, without a membership. Elevation is not part
     * of the audience, so it neither captures nor keeps a stamp from an earlier membership.
     */
    @Test
    void shouldRefuseAGuestWhoReachesTheWorkspaceOnlyByElevation() {
        long guest = account("Instance admin", Account.AppRole.APP_ADMIN);
        long former = account("Former member", Account.AppRole.APP_ADMIN);
        memberships.createMembership(home, former, WorkspaceRole.ADMIN);
        ScopeStamp asMember = capture(former, id(home)).orElseThrow();

        memberships.leave(id(home), former);

        assertThat(capture(guest, id(home))).isEmpty();
        assertThat(capture(former, id(home))).isEmpty();
        assertThat(current(asMember)).isFalse();
    }

    /** No local reader policy exists, so a stamp that names an unknown reader set is not current. */
    @Test
    void shouldHoldBackAStampWithAnUnknownReaderSet() {
        ScopeStamp stamp = capture(account, id(home)).orElseThrow();
        var unknown = new ScopeStamp(
                stamp.accountId(), stamp.accountGeneration(), 1, stamp.consentEpoch(), stamp.authority());

        assertThat(stamp.readerEpoch()).isEqualTo(ScopeStamp.NO_READER_POLICY);
        assertThat(current(unknown)).isFalse();
    }

    /**
     * A Slack Connect reader: a person from another organization in a shared channel, linked only in their own team.
     * Their question opens no request, and a link that moves to another team fails the stamp it admitted.
     */
    @Test
    void shouldOpenNoRequestForASlackConnectReader() {
        String team = "T" + suffix;
        String external = "E" + suffix;
        long connection = slackConnection(team);
        long visitor = account("Slack Connect reader", Account.AppRole.USER);
        memberships.createMembership(home, visitor, WorkspaceRole.MEMBER);
        link(visitor, "U1" + suffix, external);
        long linked = link(account, "U2" + suffix, team);

        assertThat(ask(connection, team, "U1" + suffix, visitor))
                .as("a reader from another team")
                .isNull();
        RequestRef opened = Objects.requireNonNull(ask(connection, team, "U2" + suffix, account));
        ScopeStamp admitted = storedStamp(opened);
        assertThat(currentIn(admitted, connection)).isTrue();

        owner.update("UPDATE identity SET team_key = ? WHERE id = ?", external, linked);

        assertThat(currentIn(admitted, connection))
                .as("the link now proves only another team")
                .isFalse();
        assertThat(ask(connection, team, "U2" + suffix, account)).isNull();
    }

    /** A revoked binding: no new question opens a request, and the stamp of an earlier one fails. */
    @Test
    void shouldOpenNoRequestAndFailTheEarlierStampOnARevokedBinding() {
        String team = "T" + suffix;
        long connection = slackConnection(team);
        link(account, "U3" + suffix, team);
        RequestRef opened = Objects.requireNonNull(ask(connection, team, "U3" + suffix, account));
        ScopeStamp admitted = storedStamp(opened);

        connectionService.transition(
                connections.findById(connection).orElseThrow(),
                new ConnectionService.TransitionRequest(
                        IntegrationState.UNINSTALLED,
                        "SLACK_APP_UNINSTALLED",
                        "SYSTEM",
                        null,
                        UUID.randomUUID().toString(),
                        "Audience proof"));

        assertThat(currentIn(admitted, connection)).isFalse();
        assertThat(ask(connection, team, "U3" + suffix, account)).isNull();
    }

    private Optional<ScopeStamp> capture(long who, long workspace) {
        MentorAuthorization.Capture captured = inTransaction(() -> authorization.captureApp(who, APP, workspace));
        assertThat(captured).as("no writer holds a guard").isNotInstanceOf(MentorAuthorization.Capture.Busy.class);
        return captured.stamped();
    }

    private boolean current(ScopeStamp stamp) {
        return recheck(stamp, APP);
    }

    private <T> T inTransaction(Supplier<T> work) {
        return Objects.requireNonNull(transactions.execute(status -> work.get()));
    }

    private long account(String name, Account.AppRole role) {
        var created = new Account(name);
        created.setAppRole(role);
        return Objects.requireNonNull(accounts.saveAndFlush(created).getId());
    }

    private Workspace workspace(String name) {
        return workspaces.save(WorkspaceTestFixtures.activeWorkspace(
                name + "-" + UUID.randomUUID().toString().substring(0, 8)));
    }

    /**
     * Admits a new question through the server's intake. Returns its request, or null when intake refused the asker; a
     * refusal still records the event, with the reason {@code UNAUTHORIZED}.
     */
    private @Nullable RequestRef ask(long connection, String team, String slackUser, long linked) {
        String event = "e" + suffix + events.incrementAndGet();
        String message = "1700000000." + String.format(Locale.ROOT, "%06d", events.get());
        Instant now = Instant.now();
        var envelope = new IngressEnvelope(
                IngressKind.MESSAGE,
                new ProviderEventKey(connection, event),
                new VerifiedActor(slackUser, linked),
                new Binding(id(home), connection, team),
                dm(connection),
                new MessageRef(message, message),
                "provider-event:" + event,
                now,
                now);
        Admission admission = inTransaction(() -> intake.admit(envelope, Producer.MENTOR));
        assertThat(admission).isInstanceOf(Admission.Admitted.class);
        @Nullable RequestRef request = ((Admission.Admitted) admission).request();
        if (request == null) {
            assertThat(owner.queryForObject(
                            "SELECT reason FROM mentor_event WHERE binding_id = ? AND native_event_id = ?",
                            String.class,
                            connection,
                            event))
                    .isEqualTo("UNAUTHORIZED");
        }
        return request;
    }

    /** The stamp that intake stored with the request, as the dispatch fence rebuilds it. */
    private ScopeStamp storedStamp(RequestRef request) {
        Map<String, @Nullable Object> row =
                owner.queryForMap("SELECT * FROM mentor_request WHERE id = ?", request.requestId());
        assertThat(row).containsEntry("scope_authority", "SLACK").containsEntry("scope_workspace_generation", null);
        return new ScopeStamp(
                number(row, "account_id"),
                number(row, "scope_account_generation"),
                number(row, "scope_reader_epoch"),
                number(row, "scope_consent_epoch"),
                new AuthorityScope.Slack(
                        number(row, "scope_workspace_id"),
                        number(row, "scope_binding_id"),
                        number(row, "scope_binding_generation"),
                        String.valueOf(row.get("scope_native_actor_id"))));
    }

    private boolean currentIn(ScopeStamp stamp, long connection) {
        return recheck(stamp, dm(connection));
    }

    /** Whether the stamp is current. A busy answer fails the test: no writer holds a guard here. */
    private boolean recheck(ScopeStamp stamp, Audience audience) {
        MentorAuthorization.Recheck answer = inTransaction(() -> authorization.recheck(stamp, audience));
        assertThat(answer).as("no writer holds a guard").isNotEqualTo(MentorAuthorization.Recheck.BUSY);
        return answer == MentorAuthorization.Recheck.CURRENT;
    }

    private Audience dm(long connection) {
        return new Audience(Transport.SLACK, connection, "D" + suffix, null);
    }

    private long slackConnection(String team) {
        var created = connections.saveAndFlush(new Connection(
                home,
                IntegrationKind.SLACK,
                team,
                new ConnectionConfig.SlackConfig(team, "Engineering", null, Set.of())));
        connectionService.transition(
                created,
                new ConnectionService.TransitionRequest(
                        IntegrationState.ACTIVE,
                        "TEST_CONNECTED",
                        "SYSTEM",
                        null,
                        UUID.randomUUID().toString(),
                        "Audience proof"));
        return Objects.requireNonNull(created.getId());
    }

    private long link(long to, String slackUser, String team) {
        IdentityProvider slack = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() -> providers.save(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        Identity identity = new Identity();
        identity.setAccount(accounts.findById(to).orElseThrow());
        identity.setProviderId(Objects.requireNonNull(slack.getId()));
        identity.setProviderUserKey(slackUser);
        identity.setTeamKey(team);
        identity.setLinkedVia(Identity.LinkedVia.MANUAL);
        return Objects.requireNonNull(identities.saveAndFlush(identity).getId());
    }

    private static long number(Map<String, @Nullable Object> row, String column) {
        return ((Number) Objects.requireNonNull(row.get(column))).longValue();
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }
}
