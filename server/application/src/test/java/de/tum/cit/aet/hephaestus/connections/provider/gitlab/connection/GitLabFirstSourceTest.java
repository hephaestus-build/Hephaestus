package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProvisioning;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.SelectedRepositoryVerifier.Account;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.SelectedRepositoryVerifier.SelectedRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.CurrentAccountUsers;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource.Confirmed;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource.Repository;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource.Request;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Tag("unit")
@ExtendWith(MockitoExtension.class)
class GitLabFirstSourceTest extends BaseUnitTest {

    private static final String SERVER = "https://gitlab.example.com";

    @Mock
    private ConfiguredGitLabInstance instance;

    @Mock
    private CurrentAccountUsers accounts;

    @Mock
    private SelectedRepositoryVerifier groups;

    @Mock
    private ConnectionProvisioning connect;

    @InjectMocks
    private GitLabFirstSource source;

    @Test
    void shouldFollowTheWholeGroupWhenNoProjectIsChosen() {
        when(instance.require(null)).thenReturn(SERVER);
        when(groups.account("glpat-test", SERVER, "my-group")).thenReturn(new Account(42L, "my-group"));

        assertThat(source.confirm(new Request("my-group", null, null, "glpat-test", null)))
                .isEqualTo(new Confirmed(SERVER, "my-group", 42L, AccountType.ORG, RepositorySelection.ALL, List.of()));
        verify(groups, never()).verify(anyString(), any(), anyString(), anyCollection());
        // The start of the server confirms its token here too, without a signed-in person.
        verifyNoInteractions(accounts);
    }

    @Test
    void shouldFollowTheChosenProjectsAsGitLabReportsThem() {
        when(instance.require(SERVER)).thenReturn(SERVER);
        when(groups.verify("glpat-test", SERVER, "my-group", Set.of(5L)))
                .thenReturn(List.of(new SelectedRepository(5L, "my-group/five")));
        when(groups.account("glpat-test", SERVER, "my-group")).thenReturn(new Account(42L, "my-group"));

        assertThat(source.confirm(new Request("my-group", null, SERVER, "glpat-test", Set.of(5L))))
                .isEqualTo(new Confirmed(
                        SERVER,
                        "my-group",
                        42L,
                        AccountType.ORG,
                        RepositorySelection.SELECTED,
                        List.of(new Repository(5L, "my-group/five"))));
    }

    @Test
    void shouldFollowTheGroupOfTheIdUnderItsPresentPath() {
        when(instance.require(SERVER)).thenReturn(SERVER);
        when(groups.account("glpat-test", SERVER, 42L)).thenReturn(new Account(42L, "renamed-group"));
        when(groups.verify("glpat-test", SERVER, "renamed-group", Set.of(5L)))
                .thenReturn(List.of(new SelectedRepository(5L, "renamed-group/five")));

        assertThat(source.findsAccountById()).isTrue();
        assertThat(source.confirm(new Request("my-group", 42L, SERVER, "glpat-test", Set.of(5L))))
                .isEqualTo(new Confirmed(
                        SERVER,
                        "renamed-group",
                        42L,
                        AccountType.ORG,
                        RepositorySelection.SELECTED,
                        List.of(new Repository(5L, "renamed-group/five"))));
    }

    /** Without exactly one link on the server, nobody proved who the owner is. */
    @Test
    void shouldRefuseAnAccountWithoutExactlyOneLinkOnTheServer() {
        when(instance.require(SERVER)).thenReturn(SERVER);
        when(accounts.providerLinks("GITLAB"))
                .thenReturn(List.of("https://gitlab.com"))
                .thenReturn(List.of(SERVER, SERVER))
                .thenReturn(List.of(SERVER));

        for (int links = 0; links < 2; links++) {
            assertThatThrownBy(() -> source.requireLinkedPerson(SERVER))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            refused -> assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        }
        assertThatCode(() -> source.requireLinkedPerson(SERVER)).doesNotThrowAnyException();

        verifyNoInteractions(groups);
    }

    @Test
    void shouldConnectTheConfirmedGroup() {
        source.attach(
                11L,
                new Confirmed(SERVER, "my-group", 42L, AccountType.ORG, RepositorySelection.ALL, List.of()),
                "glpat-test");

        verify(connect)
                .withToken(11L, new GitLabConfig(SERVER, 42L, null), "my-group", "glpat-test", "create-workspace-11");
    }
}
