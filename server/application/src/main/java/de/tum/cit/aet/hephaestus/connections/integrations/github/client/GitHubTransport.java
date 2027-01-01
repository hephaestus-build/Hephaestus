package de.tum.cit.aet.hephaestus.connections.integrations.github.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration.Server;
import de.tum.cit.aet.hephaestus.connections.integrations.ProviderTransport;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Transport;
import de.tum.cit.aet.hephaestus.connections.integrations.github.AppInstallations;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubRequests;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubRequests.Conversation;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubWorkRequests;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubWorkRequests.File;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubWorkRequests.Files;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubWorkRequests.Revision;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubTransport implements ProviderTransport {
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private final GitHubCalls calls;
    private final AppInstallations installations;
    private final GitHubRequests requests;

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Account(long id) {}

    @Override
    public String provider() {
        return "github";
    }

    @Override
    public Transport bind(
            Receiver receiver,
            long server,
            URI origin,
            String team,
            ConnectionVersion version,
            Set<Operation> allowed,
            Optional<CredentialBundle> credential) {
        var access = calls.ofWorkspace(
                receiver.workspaceId(),
                new ConnectionFencingToken(
                        receiver.connectionId(), IntegrationKind.GITHUB, version.lifecycle(), version.credential()));
        var account = credential.orElse(null) instanceof CredentialBundle.BearerToken
                ? access.read(TIMEOUT, Account.class, "/user").getBody()
                : access.read(TIMEOUT, Account.class, "/users/{login}", installations.appLogin())
                        .getBody();
        if (account == null || account.id() <= 0) throw new SecurityException("Unknown GitHub author");
        var identity = new Principal(
                receiver.workspaceId(), receiver.connectionId(), server, provider(), team, Long.toString(account.id()));
        var rights = Set.copyOf(allowed);
        return new Transport() {
            @Override
            public Principal principal() {
                return identity;
            }

            @Override
            @SuppressWarnings("unchecked")
            public <Q, R> R read(Read<Q, R> operation, Q request) {
                if (operation == GitHubWorkRequests.INSPECT && receiver.equals(request))
                    return (R) new Server(origin, Optional.empty(), identity.account(), Set.of(), rights);
                if (operation == GitHubWorkRequests.REVISION && request instanceof Conversation at)
                    return (R) Objects.requireNonNull(access.read(
                                    TIMEOUT,
                                    Revision.class,
                                    "/repos/" + at.repository() + (at.review() ? "/pulls/" : "/issues/") + at.number())
                            .getBody());
                if (operation == GitHubWorkRequests.FILES && request instanceof Files files)
                    return (R) List.of(Objects.requireNonNull(access.read(
                                    TIMEOUT,
                                    File[].class,
                                    "/repos/" + files.pull().repository()
                                            + "/pulls/{number}/files?per_page=100&page={page}",
                                    files.pull().number(),
                                    files.page())
                            .getBody()));
                return requests.read(access, operation, request);
            }

            @Override
            public <Q, R> R change(Change<Q, R> operation, Q request) {
                return requests.change(access, operation, request);
            }
        };
    }
}
