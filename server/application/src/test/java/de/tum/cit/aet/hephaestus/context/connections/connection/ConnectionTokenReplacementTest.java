package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionTokenReplacement.TokenSnapshot;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.MemberLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatcher;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.web.server.ResponseStatusException;

@ExtendWith(MockitoExtension.class)
class ConnectionTokenReplacementTest extends BaseUnitTest {

    private static final BearerToken NEW_TOKEN = new BearerToken("ghp-new", null);
    private static final Question GITHUB = new Question("https://github.com", "ghp-new", null, List.of());
    private static final ConnectionConfig PAT = new GitHubPatConfig(null);

    @Mock
    private ConnectionRepository connections;

    @Mock
    private ReplaceToken replaceToken;

    @Mock
    private TokenCheck providerCheck;

    @Mock
    private ConnectedRepositories repositories;

    @Mock
    private WorkspaceLocks workspaces;

    @Mock
    private MemberLocks memberLocks;

    @Mock
    private AuditLog configAudit;

    @Mock
    private PlatformTransactionManager transactionManager;

    private static final ArgumentMatcher<Cause> ENTERED_BY_THE_ADMIN =
            cause -> "ADMIN".equals(cause.actorKind()) && Objects.equals(cause.actorAccountId(), 42L);

    private ConnectionTokenReplacement tokens;

    @BeforeEach
    void setUp() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        tokens = replacementWithTheCheckOf(IntegrationKind.GITHUB);
    }

    private ConnectionTokenReplacement replacementWithTheCheckOf(IntegrationKind kind) {
        when(providerCheck.kind()).thenReturn(kind);
        return new ConnectionTokenReplacement(
                connections,
                replaceToken,
                new TokenChecks(List.of(providerCheck)),
                repositories,
                workspaces,
                memberLocks,
                configAudit,
                Clock.fixed(Instant.parse("2026-09-05T08:00:00Z"), ZoneOffset.UTC),
                transactionManager);
    }

    /** The connection with ID 11 in workspace 7. */
    private Connection stored(IntegrationKind kind, ConnectionConfig config, ConnectionState state) {
        Connection connection = new Connection(7L, kind, config);
        ReflectionTestUtils.setField(connection, "id", 11L);
        ReflectionTestUtils.setField(connection, "state", state);
        when(connections.findByIdAndWorkspaceId(11L, 7L)).thenReturn(Optional.of(connection));
        return connection;
    }

    /** The active GitHub connection. */
    private Connection connected() {
        lenient().when(providerCheck.check(any())).thenReturn(new Answer.Confirmed(PAT));
        return stored(IntegrationKind.GITHUB, PAT, ConnectionState.ACTIVE);
    }

    private void verifyNothingStored() {
        verify(replaceToken, never()).replace(anyLong(), any(), any(), any());
        verifyNoInteractions(configAudit);
    }

    private static void assertRefused(ThrowingCallable replacement, HttpStatus status, String reason) {
        assertThatThrownBy(replacement).isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
            assertThat(refused.getStatusCode()).isEqualTo(status);
            assertThat(refused.getReason()).isEqualTo(reason);
        });
    }

    @Test
    void shouldStoreNothingWhenTheProviderRefusesTheReplacement() {
        connected();
        when(providerCheck.check(GITHUB)).thenReturn(new Answer.Refused("GitHub does not accept this token."));

        assertRefused(
                () -> tokens.replace(7L, 11L, "ghp-new", 42L),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "GitHub does not accept this token.");

        verifyNothingStored();
    }

    @Test
    void shouldSayThatTheStoredTokenStaysWhenTheProviderDoesNotAnswer() {
        connected();
        when(providerCheck.check(GITHUB)).thenReturn(new Answer.Unanswered("GitHub did not confirm this token"));

        assertRefused(
                () -> tokens.replace(7L, 11L, "ghp-new", 42L),
                HttpStatus.BAD_GATEWAY,
                "GitHub did not confirm this token, so Hephaestus kept the stored one. Try again in a moment.");

        verifyNothingStored();
    }

    /** The check gets what it asks the provider about: the server and the account that the connection follows. */
    @Test
    void shouldCheckTheTokenForTheServerAndTheAccountOfTheConnection() {
        var gitlab = new GitLabConfig("https://gitlab.example.com", 42L, null);
        stored(IntegrationKind.GITLAB, gitlab, ConnectionState.ACTIVE);
        when(providerCheck.check(new Question("https://gitlab.example.com", "glpat-new", "42", List.of())))
                .thenReturn(new Answer.Refused("refused"));

        assertRefused(
                () -> replacementWithTheCheckOf(IntegrationKind.GITLAB).replace(7L, 11L, "glpat-new", 42L),
                HttpStatus.UNPROCESSABLE_CONTENT,
                "refused");

        verifyNothingStored();
    }

    @Test
    void shouldStoreNothingWhenTheCheckConfirmsAnotherAccount() {
        stored(
                IntegrationKind.OUTLINE,
                new OutlineConfig("https://outline.example.com", "team-1"),
                ConnectionState.ACTIVE);
        when(providerCheck.check(any()))
                .thenReturn(new Answer.Confirmed(new OutlineConfig("https://outline.example.com", "team-2")));

        assertThatThrownBy(
                        () -> replacementWithTheCheckOf(IntegrationKind.OUTLINE).replace(7L, 11L, "ol-new", 42L))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("ol-new");

        verifyNothingStored();
    }

    @Test
    void shouldNotAskTheProviderForAConnectionThatNamesNoServer() {
        stored(IntegrationKind.OUTLINE, OutlineConfig.withoutServer("team-1"), ConnectionState.ACTIVE);

        assertRefused(
                () -> replacementWithTheCheckOf(IntegrationKind.OUTLINE).replace(7L, 11L, "ol-new", 42L),
                HttpStatus.CONFLICT,
                "This connection names no Outline server. Disconnect it, then connect Outline again.");

        verify(providerCheck, never()).check(any());
        verifyNothingStored();
    }

    /** The monitors of a workspace belong to its source control, so another tool is not asked about them. */
    @Test
    void shouldHandOverTheAvailableRepositoriesOnlyToSourceControl() {
        lenient().when(repositories.reachableIds(7L, 11L)).thenReturn(new LinkedHashSet<>(List.of(1L, 2L)));
        connected();
        when(providerCheck.check(any())).thenReturn(new Answer.Refused("refused"));

        assertThatThrownBy(() -> tokens.replace(7L, 11L, "ghp-new", 42L)).isInstanceOf(ResponseStatusException.class);
        verify(providerCheck).check(new Question("https://github.com", "ghp-new", null, List.of(1L, 2L)));

        stored(
                IntegrationKind.OUTLINE,
                new OutlineConfig("https://outline.example.com", "team-1"),
                ConnectionState.ACTIVE);

        assertThatThrownBy(
                        () -> replacementWithTheCheckOf(IntegrationKind.OUTLINE).replace(7L, 11L, "ol-new", 42L))
                .isInstanceOf(ResponseStatusException.class);
        verify(providerCheck).check(new Question("https://outline.example.com", "ol-new", "team-1", List.of()));
    }

    /** The provider answered for the credential of the first read. Another admin's change since then must win. */
    @Test
    void shouldRefuseTheReplacementWhenTheConnectionChangedDuringTheCheck() {
        var fence = connected().fencingToken();
        when(workspaces.holdActive(7L)).thenReturn(true);
        when(memberLocks.holdAdmin(7L, 42L)).thenReturn(true);
        when(replaceToken.replace(eq(7L), eq(NEW_TOKEN), eq(fence), argThat(ENTERED_BY_THE_ADMIN)))
                .thenReturn(Optional.empty());

        assertThatThrownBy(() -> tokens.replace(7L, 11L, "ghp-new", 42L))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        conflict -> assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verifyNoInteractions(configAudit);
    }

    /** A suspension changes the workspace and not the connection, so the fence of the credential cannot see it. */
    @Test
    void shouldStoreNothingWhenTheWorkspaceWasSuspendedDuringTheCheck() {
        connected();
        when(workspaces.holdActive(7L)).thenReturn(false);

        assertThatThrownBy(() -> tokens.replace(7L, 11L, "ghp-new", 42L))
                .isInstanceOfSatisfying(ResponseStatusException.class, conflict -> {
                    assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(conflict.getReason()).contains("workspace is no longer active");
                });

        verify(providerCheck).check(GITHUB);
        verifyNothingStored();
    }

    @Test
    void shouldNotSendATokenToTheProviderForAConnectionThatTakesNone() {
        stored(IntegrationKind.GITHUB, new GitHubAppConfig(200L, null), ConnectionState.ACTIVE);

        assertThatThrownBy(() -> tokens.replace(7L, 11L, "ghp-new", 42L))
                .isInstanceOf(ConnectionModeConflictException.class);

        verify(providerCheck, never()).check(any());
        verifyNothingStored();
    }

    @ParameterizedTest
    @EnumSource(value = ConnectionState.class, names = "ACTIVE", mode = EnumSource.Mode.EXCLUDE)
    void shouldNotSendATokenToTheProviderForAConnectionThatIsNotActive(ConnectionState state) {
        stored(IntegrationKind.GITHUB, PAT, state);

        assertThatThrownBy(() -> tokens.replace(7L, 11L, "ghp-new", 42L))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        conflict -> assertThat(conflict.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));

        verify(providerCheck, never()).check(any());
        verifyNothingStored();
    }

    /** An instance admin can turn an integration off while a workspace still has its connection. */
    @Test
    void shouldStoreNothingWhenNoCheckOfTheIntegrationRuns() {
        stored(IntegrationKind.OUTLINE, new OutlineConfig("https://outline.example.com", null), ConnectionState.ACTIVE);

        assertThatThrownBy(() -> tokens.replace(7L, 11L, "ol-new", 42L))
                .isInstanceOf(ConnectionModeConflictException.class);

        verify(providerCheck, never()).check(any());
        verifyNothingStored();
    }

    @Test
    void shouldReplaceTheTokenAndRecordItInOneTransactionAfterTheCheck() {
        var connection = connected();
        var fence = connection.fencingToken();
        when(workspaces.holdActive(7L)).thenReturn(true);
        when(memberLocks.holdAdmin(7L, 42L)).thenReturn(true);
        when(replaceToken.replace(eq(7L), eq(NEW_TOKEN), eq(fence), argThat(ENTERED_BY_THE_ADMIN)))
                .thenReturn(Optional.of(new BearerTokenReplacement(connection, true)));

        tokens.replace(7L, 11L, "ghp-new", 42L);

        // The audit says what the write reported, not what an earlier look at the row suggested.
        ArgumentCaptor<ConfigAuditEntry> audited = ArgumentCaptor.forClass(ConfigAuditEntry.class);
        verify(configAudit).record(audited.capture());
        assertThat(audited.getValue().before()).isEqualTo(new TokenSnapshot(11L, true, "GITHUB", null));
        assertThat(audited.getValue().after())
                .isEqualTo(new TokenSnapshot(11L, true, "GITHUB", Instant.parse("2026-09-05T08:00:00Z")));
        // No transaction is open while the provider answers, and the audit commits with the token.
        InOrder order = inOrder(transactionManager, providerCheck, workspaces, memberLocks, replaceToken, configAudit);
        order.verify(transactionManager).commit(any());
        order.verify(providerCheck).check(GITHUB);
        order.verify(transactionManager).getTransaction(any());
        order.verify(workspaces).holdActive(7L);
        // The role is asked under the workspace row, which each role change locks first.
        order.verify(memberLocks).holdAdmin(7L, 42L);
        order.verify(replaceToken).replace(anyLong(), any(), any(), any());
        order.verify(configAudit).record(any());
        order.verify(transactionManager).commit(any());
    }
}
