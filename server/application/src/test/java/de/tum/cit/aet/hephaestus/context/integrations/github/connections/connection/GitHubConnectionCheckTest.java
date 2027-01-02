package de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredConnectionQuery.StoredConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials.StoredCredential;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionCheck.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionCheckDTO;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential.GitHubAppTokenService;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.credential.GitHubAppTokenService.InstallationGrants;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;

class GitHubConnectionCheckTest extends BaseUnitTest {
    private static final long INSTALLATION = 77;

    private final StoredCredentials credentials = mock(StoredCredentials.class);
    private final GitHubAppTokenService app = mock(GitHubAppTokenService.class);
    private ClientResponse.Builder user = answer(HttpStatus.OK, "{\"id\":5}");

    private static ClientResponse.Builder answer(HttpStatus status, String body) {
        return ClientResponse.create(status)
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .body(body);
    }

    private Answer check(ConnectionConfig config) {
        var connection = mock(StoredConnection.class);
        when(connection.config()).thenReturn(config);
        when(credentials.find(1, 10, IntegrationKind.GITHUB, ConnectionPurpose.WORK))
                .thenReturn(Optional.of(new StoredCredential(connection, null)));
        var github = GitHubCallsFixture.over(
                (request, _) -> {
                    assertThat(request.method().name()).isEqualTo("GET");
                    assertThat(request.url().getPath()).isEqualTo("/user");
                    return Mono.just(user.build());
                },
                "stored");
        return new GitHubConnectionCheck(credentials, app, github).check(1, 10);
    }

    private Answer installed() {
        return check(new GitHubAppConfig(INSTALLATION, null));
    }

    private void granted(Map<String, String> permissions) {
        when(app.grants(INSTALLATION)).thenReturn(new InstallationGrants(null, permissions));
    }

    private static Answer known(ConnectionCheckDTO state) {
        return new Answer.Known(state);
    }

    @Test
    void shouldReportNothingMissingWhenTheInstallationGrantsEachPermission() {
        granted(GitHubConnectionCheck.REQUIRED);
        assertThat(installed()).isEqualTo(known(ConnectionCheckDTO.permitted(List.of(), true)));
    }

    @Test
    void shouldNameAMissingPermissionAndALowerLevel() {
        var permissions = new HashMap<>(GitHubConnectionCheck.REQUIRED);
        permissions.remove("checks");
        permissions.put("pull_requests", "read");
        permissions.put("members", "write");
        granted(permissions);
        assertThat(installed())
                .isEqualTo(known(ConnectionCheckDTO.permitted(List.of("checks: read", "pull_requests: write"), false)));
    }

    @Test
    void shouldReportRefusalWhenTheInstallationIsSuspendedOrGone() {
        when(app.grants(INSTALLATION))
                .thenReturn(new InstallationGrants(Instant.EPOCH, GitHubConnectionCheck.REQUIRED))
                .thenThrow(new InstallationNotFoundException(INSTALLATION));
        assertThat(installed()).isEqualTo(known(ConnectionCheckDTO.refused()));
        assertThat(installed()).isEqualTo(known(ConnectionCheckDTO.refused()));
    }

    @Test
    void shouldNotReportRefusalWhenGitHubDoesNotAnswer() {
        when(app.grants(INSTALLATION)).thenThrow(new UncheckedIOException(new IOException("down")));
        assertThat(installed()).isInstanceOf(Answer.Unknown.class);
    }

    @Test
    void shouldReadTheScopesOfAClassicToken() {
        user.header("X-OAuth-Scopes", "admin:org, workflow");
        assertThat(check(new GitHubPatConfig(null)))
                .isEqualTo(known(ConnectionCheckDTO.permitted(List.of("read:project", "repo"), false)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"read:project", "project"})
    void shouldReportNothingMissingWhenAClassicTokenReadsProjects(String scope) {
        user.header("X-OAuth-Scopes", "repo, read:org, " + scope);
        assertThat(check(new GitHubPatConfig(null))).isEqualTo(known(ConnectionCheckDTO.permitted(List.of(), true)));
    }

    @Test
    void shouldLeaveThePermissionsOpenWhenTheTokenNamesNone() {
        assertThat(check(new GitHubPatConfig(null))).isEqualTo(known(ConnectionCheckDTO.undescribed()));
    }

    @Test
    void shouldSeparateARefusedTokenFromAFailure() {
        user = answer(HttpStatus.UNAUTHORIZED, "{}");
        assertThat(check(new GitHubPatConfig(null))).isEqualTo(known(ConnectionCheckDTO.refused()));
        user = answer(HttpStatus.BAD_GATEWAY, "{}");
        assertThat(check(new GitHubPatConfig(null))).isInstanceOf(Answer.Unknown.class);
    }

    @Test
    void shouldFindNothingWhenTheWorkspaceHasNoSuchConnection() {
        var check = new GitHubConnectionCheck(
                credentials, app, GitHubCallsFixture.over((request, next) -> next.exchange(request), "stored"));
        when(credentials.find(2, 10, IntegrationKind.GITHUB, ConnectionPurpose.WORK))
                .thenReturn(Optional.empty());
        assertThatThrownBy(() -> check.check(2, 10)).isInstanceOf(EntityNotFoundException.class);
    }
}
