package de.tum.cit.aet.hephaestus.context.integrations.github.connections.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Server;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderTransport;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Transport;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.AppInstallations;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests.Conversation;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubWorkRequests;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubWorkRequests.Revision;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.net.URI;
import java.time.Duration;
import java.util.EnumSet;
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
            Optional<CredentialBundle> credential,
            ConnectionPurpose purpose) {
        var access = calls.ofWorkspace(
                receiver.workspaceId(),
                new ConnectionFencingToken(
                        receiver.connectionId(), IntegrationKind.GITHUB, version.lifecycle(), version.credential()),
                purpose);
        var account = credential.orElse(null) instanceof CredentialBundle.BearerToken
                ? access.read(TIMEOUT, Account.class, "/user").getBody()
                : access.read(TIMEOUT, Account.class, "/users/{login}", installations.appLogin())
                        .getBody();
        if (account == null || account.id() <= 0) throw new SecurityException("Unknown GitHub author");
        var identity = new Principal(
                receiver.workspaceId(), receiver.connectionId(), server, provider(), team, Long.toString(account.id()));
        return new Transport() {
            @Override
            public Principal principal() {
                return identity;
            }

            @Override
            @SuppressWarnings("unchecked")
            public <Q, R> R read(Read<Q, R> operation, Q request) {
                if (operation == GitHubWorkRequests.INSPECT && receiver.equals(request))
                    return (R) new Server(
                            origin, Optional.empty(), identity.account(), Set.of(), EnumSet.allOf(Operation.class));
                if (operation == GitHubWorkRequests.REVISION && request instanceof Conversation at)
                    return (R) Objects.requireNonNull(access.read(
                                    TIMEOUT,
                                    Revision.class,
                                    "/repos/" + at.repository() + (at.review() ? "/pulls/" : "/issues/") + at.number())
                            .getBody());
                return requests.read(access, operation, request);
            }

            @Override
            public <Q, R> R change(Change<Q, R> operation, Q request) {
                return requests.change(access, operation, request);
            }
        };
    }
}
