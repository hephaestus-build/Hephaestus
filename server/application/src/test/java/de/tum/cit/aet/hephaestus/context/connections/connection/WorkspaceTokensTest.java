package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.InstanceToolsDTO.InstanceToolDTO;
import de.tum.cit.aet.hephaestus.context.connections.connection.WorkspaceTokens.Confirmed;
import de.tum.cit.aet.hephaestus.context.connections.connection.WorkspaceTokens.Request;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.context.connections.contract.SelectedRepository;
import de.tum.cit.aet.hephaestus.context.connections.integrations.FirstSourceRules;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Account;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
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
                        new InstanceToolDTO(IntegrationKind.GITHUB, installation),
                        new InstanceToolDTO(IntegrationKind.GITLAB, SERVER),
                        new InstanceToolDTO(IntegrationKind.GITLAB, "https://gitlab.example.org"));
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
        return source.confirmAdditional(request);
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
        verify(connect).addSource(eq(11L), eq(GROUP), eq("renamed-group"), eq("glpat-test"), startsWith("add-source-"));
        assertThat(confirmed.toString()).doesNotContain("glpat-test");
    }

    @Test
    void shouldSayThatNothingWasConnectedWhenTheToolDoesNotAnswer() {
        when(rules.serverUrl(null)).thenReturn(SERVER);
        when(check.check(any())).thenReturn(new Answer.Unanswered("GitLab did not confirm this token"));

        assertThatThrownBy(() -> source.confirmAdditional(request(null, null)))
                .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
                    assertThat(refused.getReason())
                            .isEqualTo("GitLab did not confirm this token, so Hephaestus connected nothing."
                                    + " Try again in a moment.");
                });
    }

    @Test
    void shouldSendTheTokenNowhereWhenTheRulesRefuseTheServer() {
        when(rules.serverUrl(null)).thenThrow(new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT));

        assertThatThrownBy(() -> source.confirmAdditional(request(null, null)))
                .isInstanceOf(ResponseStatusException.class);

        verify(check, never()).check(any());
    }

    @Test
    void shouldAskNothingForAPersonWithoutALinkOrAToolWithoutTokens() {
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT)).when(rules).requireLinkedPerson(SERVER);

        assertThatThrownBy(() -> source.confirmAdditional(
                        new Request(IntegrationKind.GITLAB, "my-group", null, SERVER, "glpat-test", null)))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> source.confirmAdditional(
                        new Request(IntegrationKind.SLACK, "my-group", null, null, "glpat-test", null)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("SLACK connects no account by its token");

        verify(check, never()).check(any());
    }

    /** The request can reach a log line or an exception. */
    @Test
    void shouldNotPrintTheToken() {
        assertThat(request(null, null)).asString().contains("my-group").doesNotContain("glpat-test");
    }
}
