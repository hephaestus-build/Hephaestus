package de.tum.cit.aet.hephaestus.work.scm.common;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import de.tum.cit.aet.hephaestus.work.scm.spi.ProviderWriteGuard;
import graphql.language.OperationDefinition;
import graphql.parser.Parser;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlRequest;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClientInterceptor;
import org.springframework.web.reactive.function.client.ExchangeFilterFunction;
import reactor.core.publisher.Mono;

/**
 * Refuses a mutation unless the client carries a {@link ProviderWriteGuard} that allows it. The interceptor recognizes
 * the mutation and the filter asks the guard, so a retry inside the transport asks again.
 */
public final class MutationGuardInterceptor implements GraphQlClientInterceptor {

    private static final Object MUTATION_OPERATION = new Object();

    static final String WRITE_GUARD_ATTRIBUTE = MutationGuardInterceptor.class.getName() + ".writeGuard";

    private final Cache<String, List<OperationDefinition>> operationsByDocument =
            Caffeine.newBuilder().maximumSize(256).build();

    @Override
    public Mono<ClientGraphQlResponse> intercept(ClientGraphQlRequest request, Chain chain) {
        if (!isMutation(request.getDocument(), request.getOperationName())) {
            return chain.next(request);
        }

        String operationName = Objects.requireNonNullElse(request.getOperationName(), "anonymous");
        return chain.next(request).contextWrite(context -> context.put(MUTATION_OPERATION, operationName));
    }

    ExchangeFilterFunction httpAttemptFilter() {
        return (request, next) -> Mono.deferContextual(context -> {
            if (context.hasKey(MUTATION_OPERATION)) {
                String operation = "scm.graphql." + context.get(MUTATION_OPERATION);
                if (!(request.attributes().get(WRITE_GUARD_ATTRIBUTE) instanceof ProviderWriteGuard guard)) {
                    throw new IllegalStateException("The client may only read: operation=" + operation);
                }
                guard.requireAllowed(operation);
            }
            return next.exchange(request);
        });
    }

    private boolean isMutation(String document, @Nullable String operationName) {
        List<OperationDefinition> operations = operationsByDocument.get(
                document, source -> Parser.parse(source).getDefinitionsOfType(OperationDefinition.class));
        if (operationName != null) {
            for (OperationDefinition operation : operations) {
                if (operationName.equals(operation.getName())) {
                    return operation.getOperation() == OperationDefinition.Operation.MUTATION;
                }
            }
        }
        return operations.stream()
                .anyMatch(operation -> operation.getOperation() == OperationDefinition.Operation.MUTATION);
    }
}
