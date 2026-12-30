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
import graphql.language.NonNullType;
import graphql.language.OperationDefinition;
import graphql.parser.InvalidSyntaxException;
import graphql.parser.Parser;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.convert.DurationUnit;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClient;
import org.springframework.stereotype.Component;

@Component
record GrantedGitHubContent(
        GitHubGraphQlModel model,
        GitHubGraphQlClients clients,
        GitHubCredentials credentials,
        GitHubLimits limits,

        @Value("${hephaestus.integration.github.sync.graphql-timeout:30s}") @DurationUnit(ChronoUnit.SECONDS)
        Duration timeout,

        @Value("${hephaestus.integration.github.sync.extended-graphql-timeout:60s}") @DurationUnit(ChronoUnit.SECONDS)
        Duration extended)
        implements GitHubContent {

    @Override
    public Answer read(Grant grant, String document, Arguments args, Waiter whoWaits) {
        if (!IntegrationKind.GITHUB.path().equals(grant.connection().tool())) return new Failed(Failure.ENDED);
        if (!document.matches("[_A-Za-z][_A-Za-z0-9]*")) return new Failed(Failure.INVALID);
        try {
            var text = model.documents().getDocument(document).block();
            Map<String, @Nullable Object> variables = new HashMap<>(args.text());
            variables.putAll(args.numbers());
            var page = args.first();
            if (variables.containsKey("first")
                    || variables.size() != args.text().size() + args.numbers().size())
                return new Failed(Failure.INVALID);
            if (page != null) variables.put("first", page.start());
            if (text == null || !query(text, document, variables)) return new Failed(Failure.INVALID);
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            var bound = clients.bound(
                    args.timeout() == Timeout.EXTENDED ? extended : timeout, credentials.granted(grant), null, null);
            if (page != null && page.adaptive()) {
                int left = limits.latest(bound.limit(), Count.GRAPHQL)
                        .map(count -> count.remaining() != null ? count.remaining() : count.limit())
                        .orElse(5000);
                int start = page.start();
                if (left < 500)
                    variables.put(
                            "first", Math.min(start, left < 100 ? Math.max(5, start / 4) : Math.max(10, start / 2)));
            }
            var response = execute(bound.client().document(text).variables(variables));
            var errors = response.getErrors();
            if (!response.isValid())
                return new Failed(
                        reason(ProviderReply.graphQlSignal(response, null, e -> false)),
                        errors.size() == 1 ? errors.getFirst().getPath() : null);
            var gaps = new ArrayList<Gap>();
            for (var error : errors) {
                var cause = reason(ProviderReply.graphQlSignal(response, null, other -> !error.equals(other)));
                if (error.getPath() == null || error.getPath().isEmpty()) return new Failed(cause);
                gaps.add(new Gap(error.getPath(), cause));
            }
            var reset = limits.latest(bound.limit(), Count.GRAPHQL)
                    .filter(count -> count.remaining() != null && count.remaining() < 100)
                    .map(RateLimitSnapshot::resetAt);
            if (whoWaits == Waiter.SYNC && reset.isPresent()) {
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
            // The transport already exhausted its outage retries. Only a GraphQL error can repeat a page.
            return new Failed(cause == Failure.RETRYABLE ? Failure.UNAVAILABLE : cause);
        }
    }

    static boolean query(String text, String name, Map<String, @Nullable Object> variables) {
        var document = Parser.parse(text);
        var operations = document.getDefinitionsOfType(OperationDefinition.class);
        int fragments = document.getDefinitionsOfType(FragmentDefinition.class).size();
        if (operations.size() != 1 || document.getDefinitions().size() != 1 + fragments) return false;
        var operation = operations.getFirst();
        if (operation.getOperation() != OperationDefinition.Operation.QUERY || !name.equals(operation.getName()))
            return false;
        var unused = new HashSet<>(variables.keySet());
        for (var variable : operation.getVariableDefinitions()) {
            unused.remove(variable.getName());
            if (variable.getType() instanceof NonNullType
                    && variable.getDefaultValue() == null
                    && variables.get(variable.getName()) == null) return false;
        }
        return unused.isEmpty() && (!(variables.get("first") instanceof Integer size) || (size > 0 && size <= 100));
    }

    private static ClientGraphQlResponse execute(GraphQlClient.RequestSpec request) throws InterruptedException {
        try {
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            return Objects.requireNonNull(request.execute().block());
        } catch (RuntimeException failure) {
            var limit = ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class);
            if (limit == null) throw failure;
            Duration pause = Duration.between(Instant.now(), limit.until());
            if (pause.compareTo(Duration.ofMinutes(2)) > 0) throw limit;
            Thread.sleep(pause);
        }
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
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
