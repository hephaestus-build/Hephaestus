package de.tum.cit.aet.hephaestus.connections.provider.github.client;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.contract.Connection.Grant;
import de.tum.cit.aet.hephaestus.connections.contract.RateLimitSnapshot;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubGraphQlModel;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.connections.provider.github.client.GitHubLimits.Count;
import graphql.language.FragmentDefinition;
import graphql.language.OperationDefinition;
import graphql.parser.InvalidSyntaxException;
import graphql.parser.Parser;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.convert.DurationUnit;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.stereotype.Component;

@Component
class GrantedGitHubContent implements GitHubContent {
    private final GitHubGraphQlModel model;
    private final GitHubGraphQlClients clients;
    private final GitHubCredentials credentials;
    private final GitHubLimits limits;
    private final Duration timeout;

    GrantedGitHubContent(
            GitHubGraphQlModel model,
            GitHubGraphQlClients clients,
            GitHubCredentials credentials,
            GitHubLimits limits,
            @Value("${hephaestus.integration.github.sync.graphql-timeout:30s}") @DurationUnit(ChronoUnit.SECONDS)
                    Duration timeout) {
        this.model = model;
        this.clients = clients;
        this.credentials = credentials;
        this.limits = limits;
        this.timeout = timeout;
    }

    @Override
    public Answer read(Grant grant, DocumentName document, Arguments args, Waiter whoWaits) {
        if (whoWaits != Waiter.SYNC
                || !IntegrationKind.GITHUB.path().equals(grant.connection().tool())) return new Failed(Failure.ENDED);
        try {
            String text = model.documents().getDocument(document.name()).block();
            if (text == null
                    || !query(text, document)
                    || !args.owner().matches("[A-Za-z0-9_-]{1,100}")
                    || !args.name().matches("[A-Za-z0-9_.-]{1,100}")
                    || (args.after() != null
                            && (args.after().isBlank() || args.after().length() > 4096)))
                return new Failed(Failure.INVALID);
            var bound = clients.bound(timeout, credentials.granted(grant), null, null);
            int first = 100;
            if (document == DocumentName.GetRepositoryMilestones) {
                int left = limits.latest(bound.limit(), Count.GRAPHQL)
                        .map(count -> count.remaining() != null ? count.remaining() : count.limit())
                        .orElse(5000);
                first = left >= 500 ? 100 : left >= 100 ? 50 : 25;
            }
            var response = execute(bound.client()
                    .document(text)
                    .variable("owner", args.owner())
                    .variable("name", args.name())
                    .variable("first", first)
                    .variable("after", args.after()));
            if (!response.isValid()) return new Failed(reason(ProviderReply.graphQlSignal(response, null, e -> false)));
            var gaps = new ArrayList<Gap>();
            for (var error : response.getErrors()) {
                var cause = reason(ProviderReply.graphQlSignal(response, null, other -> other != error));
                if (error.getPath() == null || error.getPath().isEmpty()) return new Failed(cause);
                gaps.add(new Gap(error.getPath(), cause));
            }
            var reset = limits.latest(bound.limit(), Count.GRAPHQL)
                    .filter(count -> count.remaining() != null && count.remaining() < 100)
                    .map(RateLimitSnapshot::resetAt);
            if (reset.isPresent()) {
                var pause = Duration.between(Instant.now(), reset.get());
                var maximum = Duration.ofMinutes(5);
                Thread.sleep(pause.compareTo(maximum) > 0 ? maximum : pause);
            }
            return new Data(model.mapper().writeValueAsString(response.getData()), gaps);
        } catch (InvalidSyntaxException invalid) {
            return new Failed(Failure.INVALID);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return new Failed(Failure.UNAVAILABLE);
        } catch (RuntimeException failure) {
            if (ProviderReply.causeOf(failure, ConnectionEndedException.class) != null)
                return new Failed(Failure.ENDED);
            var gone = ProviderReply.causeOf(failure, InstallationNotFoundException.class);
            if (gone != null) return new Failed(new Missing(gone.getInstallationId()));
            var refused = ProviderReply.causeOf(failure, InstallationRefusedException.class);
            if (refused != null) return new Failed(new Refused(refused.getInstallationId()));
            var limit = ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class);
            if (limit != null) return new Failed(new Wait(limit.until()));
            var http = ProviderReply.refusalOf(failure);
            var cause = http == null ? Failure.UNAVAILABLE : reason(ProviderReply.signalOf(http));
            if (cause == Failure.FORBIDDEN || cause == Failure.AUTH_ERROR)
                return new Failed(new Denied(cause == Failure.AUTH_ERROR));
            // The transport already exhausted its outage retries. Only a GraphQL error can repeat a page.
            return new Failed(cause == Failure.RETRYABLE ? Failure.UNAVAILABLE : cause);
        }
    }

    static boolean query(String text, DocumentName name) {
        var document = Parser.parse(text);
        var operations = document.getDefinitionsOfType(OperationDefinition.class);
        int fragments = document.getDefinitionsOfType(FragmentDefinition.class).size();
        return operations.size() == 1
                && operations.getFirst().getOperation() == OperationDefinition.Operation.QUERY
                && name.name().equals(operations.getFirst().getName())
                && document.getDefinitions().size() == 1 + fragments;
    }

    private static ClientGraphQlResponse execute(GraphQlClient.RequestSpec request) throws InterruptedException {
        try {
            return Objects.requireNonNull(request.execute().block());
        } catch (RuntimeException failure) {
            var limit = ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class);
            if (limit == null) throw failure;
            Duration pause = Duration.between(Instant.now(), limit.until());
            if (pause.compareTo(Duration.ofMinutes(2)) > 0) throw limit;
            Thread.sleep(pause);
        }
        return Objects.requireNonNull(request.execute().block());
    }

    private static Reason reason(ProviderReply.Signal signal) {
        return switch (ProviderReply.classify(signal, Instant.now())) {
            case ProviderReply.NotFound _ -> Failure.NOT_FOUND;
            case ProviderReply.AuthLost _ -> Failure.AUTH_ERROR;
            case ProviderReply.Forbidden _ -> Failure.FORBIDDEN;
            case ProviderReply.Throttled limit -> new Wait(limit.until());
            case ProviderReply.Failed failed ->
                switch (failed.kind()) {
                    case TIMEOUT, SERVER -> Failure.RETRYABLE;
                    case CLIENT, RESOURCE_LIMIT -> Failure.CLIENT_ERROR;
                    case UNKNOWN -> Failure.INVALID;
                };
            case ProviderReply.Ok _ -> Failure.INVALID;
        };
    }
}
