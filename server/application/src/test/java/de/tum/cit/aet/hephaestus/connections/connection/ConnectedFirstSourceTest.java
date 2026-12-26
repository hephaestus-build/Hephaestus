package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.FirstSourceRules;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck.Account;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck.Answer;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource.Confirmed;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource.Owner;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource.Repository;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource.Request;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

class ConnectedFirstSourceTest extends BaseUnitTest {
    private static final String SERVER = "https://gitlab.example.com";
    private static final GitLabConfig GROUP = new GitLabConfig(SERVER, 42L, null);
    private static final Account ACCOUNT = new Account("renamed-group", AccountType.ORG);

    @Mock
    private FirstSourceRules rules;

    @Mock
    private TokenCheck check;

    @Mock
    private ConnectionProvisioning connect;

    @Mock
    private ConnectedRepositories followed;

    private ConnectedFirstSource source;

    @BeforeEach
    void setUp() {
        when(rules.kind()).thenReturn(IntegrationKind.GITLAB);
        when(check.kind()).thenReturn(IntegrationKind.GITLAB);
        source = new ConnectedFirstSource(List.of(rules), new TokenChecks(List.of(check)), followed, connect);
    }

    private static Request request(@Nullable Long accountId, @Nullable Set<Long> chosen) {
        return new Request(IntegrationKind.GITLAB, "my-group", accountId, null, "glpat-test", chosen);
    }

    private static Question question(@Nullable String accountId, Set<Long> chosen) {
        return new Question(SERVER, "glpat-test", accountId, "my-group", List.of(), chosen);
    }

    private void readsFrom(boolean choosesRepositories) {
        when(rules.serverUrl(null)).thenReturn(SERVER);
        when(rules.choosesRepositories()).thenReturn(choosesRepositories);
    }

    private Confirmed confirmed(Question question, List<TokenCheck.Repository> chosen, Request request) {
        when(check.check(question)).thenReturn(new Answer.Confirmed(GROUP, ACCOUNT, chosen));
        return source.confirm(request);
    }

    private static void attach(Confirmed confirmed) {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            confirmed.attach(11L);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    /** The account is stored under the name that the tool reports now, not under the one of the request. */
    @Test
    void shouldFollowTheWholeAccountWhenNoRepositoryIsChosen() {
        readsFrom(true);

        var confirmed = confirmed(question("42", Set.of()), List.of(), request(42L, null));

        assertThat(confirmed)
                .usingRecursiveComparison()
                .ignoringFields("connection")
                .isEqualTo(new Confirmed(SERVER, "renamed-group", AccountType.ORG, id -> {}));
        attach(confirmed);
        verify(followed).followFirst(11L, true, List.of());
    }

    @Test
    void shouldFollowTheChosenRepositoriesAsTheToolReportsThem() {
        readsFrom(true);

        var confirmed = confirmed(
                question(null, Set.of(5L)),
                List.of(new TokenCheck.Repository(5L, "renamed-group/five")),
                request(null, Set.of(5L)));

        attach(confirmed);
        // The connection comes last, so that its first sync finds the list and the lock order holds.
        InOrder order = inOrder(followed, connect);
        order.verify(followed).followFirst(11L, false, List.of(new Repository(5L, "renamed-group/five")));
        order.verify(connect).withToken(11L, GROUP, "renamed-group", "glpat-test", "create-workspace-11");
    }

    @Test
    void shouldLeaveTheChoiceOpenForAToolThatKnowsNone() {
        readsFrom(false);

        attach(confirmed(question(null, Set.of()), List.of(), request(null, null)));

        verifyNoInteractions(followed);
    }

    @Test
    void shouldConnectWhatTheToolConfirmedInTheTransactionOfTheCaller() {
        readsFrom(true);
        var confirmed = confirmed(question(null, Set.of()), List.of(), request(null, null));

        assertThatThrownBy(() -> confirmed.attach(11L)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(followed, connect);

        attach(confirmed);
        verify(connect).withToken(11L, GROUP, "renamed-group", "glpat-test", "create-workspace-11");
        assertThat(confirmed.toString()).doesNotContain("glpat-test");
    }

    @Test
    void shouldSayThatNoWorkspaceWasCreatedWhenTheToolDoesNotAnswer() {
        when(rules.serverUrl(null)).thenReturn(SERVER);
        when(check.check(any())).thenReturn(new Answer.Unanswered("GitLab did not confirm this token"));

        assertThatThrownBy(() -> source.confirm(request(null, null)))
                .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(refused.getReason())
                            .isEqualTo("GitLab did not confirm this token, so Hephaestus created no workspace."
                                    + " Try again in a moment.");
                });
    }

    @Test
    void shouldSendTheTokenNowhereWhenTheRulesRefuseTheServer() {
        when(rules.serverUrl(null)).thenThrow(new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT));

        assertThatThrownBy(() -> source.confirm(request(null, null))).isInstanceOf(ResponseStatusException.class);

        verify(check, never()).check(any());
    }

    @Test
    void shouldAskTheServerOfTheToolForTheOwnerAndTheRepositoriesOfTheSettings() {
        var owner = new Owner(7L, "owner", null, null, null, null);
        var repository = new Repository(5L, "my-group/five");
        when(rules.serverUrl(null)).thenReturn(SERVER);
        when(rules.findOwner(SERVER, "glpat-test", "my-group")).thenReturn(owner);
        when(rules.findRepository(SERVER, "glpat-test", "my-group/five")).thenReturn(Optional.of(repository));

        assertThat(source.findOwner(request(null, null))).isEqualTo(owner);
        assertThat(source.findRepository(request(null, null), "my-group/five")).contains(repository);
    }

    @Test
    void shouldRefuseAToolThatCannotStartAWorkspace() {
        assertThatThrownBy(() -> source.requireLinkedPerson(IntegrationKind.SLACK, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("SLACK cannot start a workspace");
        verify(rules, never()).requireLinkedPerson(any());

        source.requireLinkedPerson(IntegrationKind.GITLAB, SERVER);
        verify(rules).requireLinkedPerson(SERVER);

        when(rules.findsAccountById()).thenReturn(true);
        assertThat(source.findsAccountById(IntegrationKind.GITLAB)).isTrue();
        when(rules.choosesRepositories()).thenReturn(true);
        assertThat(source.choosesRepositories(IntegrationKind.GITLAB)).isTrue();
        assertThat(source.canStartWorkspace(IntegrationKind.GITLAB)).isTrue();
        assertThat(source.canStartWorkspace(IntegrationKind.SLACK)).isFalse();
    }
}
