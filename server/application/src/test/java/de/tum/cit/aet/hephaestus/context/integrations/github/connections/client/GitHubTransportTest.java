package de.tum.cit.aet.hephaestus.context.integrations.github.connections.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.AppInstallations;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubWorkRequests;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.net.URI;
import java.time.Duration;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.json.JsonMapper;

class GitHubTransportTest extends BaseUnitTest {
    private static final Requests.Receiver OWNER = new Requests.Receiver(1, 2);
    private static final ConnectionVersion VERSION = new ConnectionVersion(4, 5);
    private final GitHubCalls calls = mock();
    private final GitHubCalls.Access access = mock();
    private final AppInstallations installations = mock();
    private final GitHubTransport transport = new GitHubTransport(calls, installations, new GitHubRequests());

    @BeforeEach
    void select() {
        when(calls.ofWorkspace(
                        1,
                        new ConnectionFencingToken(2, IntegrationKind.GITHUB, 4, 5),
                        ConnectionPurpose.PERSON_ERASURE))
                .thenReturn(access);
    }

    @Test
    void issueRevisionsDoNotIncludePullRequestFlags() {
        var issue = JsonMapper.builder().build().readValue("""
                {"node_id":"I_1","state":"open","updated_at":"2026-01-01T10:00:00Z","locked":false}
                """, GitHubWorkRequests.Revision.class);
        assertThat(issue.version(false)).contains("2026-01-01T10:00:00Z");
        assertThat(issue.version(true)).isEmpty();
        assertThat(issue.draft()).isNull();
        assertThat(issue.merged()).isFalse();
    }

    private Requests.Transport bind(Optional<CredentialBundle> credential) {
        return transport.bind(
                OWNER,
                3,
                URI.create("https://github.com"),
                "123",
                VERSION,
                credential,
                ConnectionPurpose.PERSON_ERASURE);
    }

    @Test
    void identifiesTheInstallationBotIndependentlyOfTheRepositoryOwner() {
        when(installations.appLogin()).thenReturn("example[bot]");
        when(access.read(
                        any(Duration.class),
                        eq(GitHubTransport.Account.class),
                        eq("/users/{login}"),
                        eq("example[bot]")))
                .thenReturn(ResponseEntity.ok(new GitHubTransport.Account(7)));
        var bound = bind(Optional.of(new CredentialBundle.AppInstallationCredential(9, "example")));
        assertThat(bound.principal()).isEqualTo(new Requests.Principal(1, 2, 3, "github", "123", "7"));
        assertThat(bound.read(GitHubWorkRequests.INSPECT, OWNER).supported()).containsOnly(Operation.values());
        assertThatThrownBy(() -> bound.read(GitHubWorkRequests.INSPECT, new Requests.Receiver(1, 9)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void usesTheActualTokenAuthorForTheReceipt() {
        when(access.read(any(Duration.class), eq(GitHubTransport.Account.class), eq("/user")))
                .thenReturn(ResponseEntity.ok(new GitHubTransport.Account(8)));
        var bound = bind(Optional.of(new CredentialBundle.BearerToken("fixture", null)));
        assertThat(bound.principal().account()).isEqualTo("8");
        verifyNoInteractions(installations);
    }
}
