package de.tum.cit.aet.hephaestus.context.connections.integrations.calls;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import graphql.language.OperationDefinition;
import graphql.parser.Parser;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlRequest;
import org.springframework.stereotype.Component;

/**
 * Tells a GraphQL mutation from a read. A client repeats only a read. Before a mutation leaves, the client asks the
 * writer's guard, and a client without a guard refuses it.
 */
@Component
public class GraphQlMutations {
    private final Cache<String, List<OperationDefinition>> operationsByDocument =
            Caffeine.newBuilder().maximumSize(256).build();

    /** The name of the mutation that this request runs, or null if it only reads. */
    public @Nullable String nameOf(ClientGraphQlRequest request) {
        List<OperationDefinition> operations = operationsByDocument.get(
                request.getDocument(), source -> Parser.parse(source).getDefinitionsOfType(OperationDefinition.class));
        String asked = request.getOperationName();
        // Without a name, or with one that the document does not have, any mutation in the document counts.
        boolean named = asked != null && operations.stream().anyMatch(operation -> asked.equals(operation.getName()));
        boolean writes = operations.stream()
                .filter(operation -> !named || Objects.equals(asked, operation.getName()))
                .anyMatch(operation -> operation.getOperation() == OperationDefinition.Operation.MUTATION);
        return writes ? Objects.requireNonNullElse(asked, "anonymous") : null;
    }
}
