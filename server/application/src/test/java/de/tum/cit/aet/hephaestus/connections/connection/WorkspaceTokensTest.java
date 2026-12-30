package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.WorkspaceProvidersDTO.AvailableWorkspaceProviderDTO;
import de.tum.cit.aet.hephaestus.connections.connection.WorkspaceTokens.Confirmed;
import de.tum.cit.aet.hephaestus.connections.connection.WorkspaceTokens.Request;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.connections.contract.SelectedRepository;
import de.tum.cit.aet.hephaestus.connections.integrations.FirstSourceRules;
import de.tum.cit.aet.hephaestus.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.connections.integrations.TokenCheck.Account;
import de.tum.cit.aet.hephaestus.connections.integrations.TokenCheck.Answer;
import de.tum.cit.aet.hephaestus.connections.integrations.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.server.ResponseStatusException;

class WorkspaceTokensTest extends BaseUnitTest {
    private static final String SERVER = "https://gitlab.example.com";
    private static final GitLabConfig GROUP = new GitLabConfig(SERVER, 42L, null);
    private static final Account ACCOUNT = new Account("renamed-group", AccountType.ORG);

    @Mock
    private FirstSourceRules rules;

    @Mock
    private TokenCheck check;

    @Mock
    private ConnectionProvisioning connect;

    private WorkspaceTokens source;

    @BeforeEach
    void setUp() {
        when(rules.kind()).thenReturn(IntegrationKind.GITLAB);
        when(check.kind()).thenReturn(IntegrationKind.GITLAB);
        source = new WorkspaceTokens(List.of(rules), new TokenChecks(List.of(check)), connect);
    }

    @Test
    void shouldListEachToolThatIsAvailableAndLeaveOutTheOthers() {
        String installation = "https://github.com/apps/hephaestus/installations/new";

        assertThat(sourceOf(
                                tool(IntegrationKind.GITLAB, SERVER, "https://gitlab.example.org"),
                                tool(IntegrationKind.GITHUB, installation))
                        .available())
                .containsExactly(
                        new AvailableWorkspaceProviderDTO(IntegrationKind.GITHUB, installation),
                        new AvailableWorkspaceProviderDTO(IntegrationKind.GITLAB, SERVER),
                        new AvailableWorkspaceProviderDTO(IntegrationKind.GITLAB, "https://gitlab.example.org"));
        assertThat(sourceOf(tool(IntegrationKind.GITLAB, " "), tool(IntegrationKind.GITHUB))
                        .available())
                .isEmpty();
    }

    private WorkspaceTokens sourceOf(FirstSourceRules... tools) {
        return new WorkspaceTokens(List.of(tools), new TokenChecks(List.of(check)), connect);
    }

    private static FirstSourceRules tool(IntegrationKind kind, String... setupUrls) {
        FirstSourceRules tool = mock(FirstSourceRules.class);
        when(tool.kind()).thenReturn(kind);
        when(tool.setupUrls()).thenReturn(List.of(setupUrls));
        return tool;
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

    /** The account is stored under the name that the tool reports now, not under the one of the request. */
    @Test
    void shouldFollowTheWholeAccountWhenNoRepositoryIsChosen() {
        readsFrom(true);

        var confirmed = confirmed(question("42", Set.of()), List.of(), request(42L, null));

        assertThat(confirmed)
                .usingRecursiveComparison()
                .ignoringFields("connection")
                .isEqualTo(new Confirmed(
                        SERVER,
                        "renamed-group",
                        AccountType.ORG,
                        new WorkspaceTokens.Choice(RepositorySelection.ALL, List.of()),
                        id -> 1L));
    }

    @Test
    void shouldFollowTheChosenRepositoriesAsTheToolReportsThem() {
        readsFrom(true);

        var confirmed = confirmed(
                question(null, Set.of(5L)),
                List.of(new TokenCheck.Repository(5L, "renamed-group/five")),
                request(null, Set.of(5L)));

        assertThat(confirmed.selection())
                .isEqualTo(new WorkspaceTokens.Choice(
                        RepositorySelection.SELECTED, List.of(new SelectedRepository(5L, "renamed-group/five"))));
    }

    @Test
    void shouldLeaveTheChoiceOpenForAToolThatKnowsNone() {
        readsFrom(false);

        assertThat(confirmed(question(null, Set.of()), List.of(), request(null, null))
                        .selection())
                .isNull();
    }

    @Test
    void shouldAddTheConfirmedGroupWithoutStartingAnotherWorkspace() {
        readsFrom(true);
        when(check.check(question("42", Set.of()))).thenReturn(new Answer.Confirmed(GROUP, ACCOUNT, List.of()));
        var confirmed = source.confirmAdditional(request(42L, null));
        verify(rules).requireLinkedPerson(null);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            confirmed.attach(11L);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        verify(connect).addSource(eq(11L), eq(GROUP), eq("renamed-group"), eq("glpat-test"), startsWith("add-source-"));
    }

    @Test
    void shouldConnectWhatTheToolConfirmedInTheTransactionOfTheCaller() {
        readsFrom(true);
        var confirmed = confirmed(question(null, Set.of()), List.of(), request(null, null));

        assertThatThrownBy(() -> confirmed.attach(11L)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(connect);

        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            confirmed.attach(11L);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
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
