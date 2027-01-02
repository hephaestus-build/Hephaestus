package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client;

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
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabNotes;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Diff;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Diffs;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Report;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Revision;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Subject;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.net.URI;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
@RequiredArgsConstructor
class GitLabTransport implements ProviderTransport {
    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    private final GitLabCalls calls;

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Account(long id) {}

    @Override
    public String provider() {
        return "gitlab";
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
                        receiver.connectionId(), IntegrationKind.GITLAB, version.lifecycle(), version.credential()),
                purpose);
        var account = access.read(TIMEOUT, Account.class, "/user").getBody();
        if (account == null || account.id() <= 0) throw new SecurityException("Unknown GitLab author");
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
                if (operation == GitLabWorkRequests.INSPECT && receiver.equals(request))
                    return (R) new Server(
                            origin, Optional.empty(), identity.account(), Set.of(), EnumSet.allOf(Operation.class));
                if (operation == GitLabWorkRequests.REVISION && request instanceof Subject subject)
                    return (R) Objects.requireNonNull(
                            access.read(TIMEOUT, Revision.class, subject.path()).getBody());
                if (operation == GitLabWorkRequests.DIFFS && request instanceof Diffs page)
                    return (R) List.of(Objects.requireNonNull(access.read(
                                    TIMEOUT,
                                    Diff[].class,
                                    page.subject().path() + "/diffs?per_page=100&page={page}",
                                    page.page())
                            .getBody()));
                if (operation == GitLabWorkRequests.JOB_VISIBILITY && request instanceof String path)
                    return (R) Objects.requireNonNull(access.graphQl(TIMEOUT)
                            .documentName("GetProjectJobVisibility")
                            .variable("fullPath", path)
                            .execute()
                            .block(TIMEOUT));
                if (operation == GitLabWorkRequests.TESTS && request instanceof Report report) {
                    var query = access.graphQl(TIMEOUT)
                            .documentName(
                                    report.build().isPresent()
                                            ? "GetMergeRequestTestCases"
                                            : "GetMergeRequestTestSuites")
                            .variable("fullPath", report.path())
                            .variable("iid", Integer.toString(report.iid()));
                    report.after().ifPresent(after -> query.variable("after", after));
                    report.build()
                            .ifPresent(build ->
                                    query.variable("buildIds", List.of(build)).variable("job", report.jobId()));
                    return (R) Objects.requireNonNull(query.execute().block(TIMEOUT));
                }
                return GitLabNotes.read(access, operation, request);
            }

            @Override
            public <Q, R> R change(Change<Q, R> operation, Q request) {
                return GitLabNotes.change(access, operation, request, identity.account());
            }
        };
    }
}
