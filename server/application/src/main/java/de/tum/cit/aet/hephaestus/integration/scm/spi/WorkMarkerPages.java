package de.tum.cit.aet.hephaestus.integration.scm.spi;

import de.tum.cit.aet.hephaestus.integration.scm.spi.WorkMarkerReader.ReadFailure;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.GraphQlClient;

/** Reads GraphQL marker pages and fails closed on a partial response or a cursor loop. */
public final class WorkMarkerPages {
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

    private WorkMarkerPages() {}

    public static void pages(
            Function<@Nullable String, Map<?, ?>> load,
            String hasMore,
            String cursorField,
            Consumer<Map<?, ?>> consume) {
        var visited = new HashSet<String>();
        String cursor = null;
        while (true) {
            var page = load.apply(cursor);
            if (!(page.get("pageInfo") instanceof Map<?, ?> info) || !(page.get("nodes") instanceof List<?> nodes))
                throw new ReadFailure("incomplete-page");
            for (var value : nodes) {
                if (!(value instanceof Map<?, ?> node)) throw new ReadFailure("incomplete-page");
                consume.accept(node);
            }
            if (Boolean.FALSE.equals(info.get(hasMore))) return;
            if (!Boolean.TRUE.equals(info.get(hasMore))) throw new ReadFailure("incomplete-page");
            cursor = string(info, cursorField);
            if (!visited.add(cursor)) throw new ReadFailure("incomplete-page");
        }
    }

    public static ClientGraphQlResponse request(
            GraphQlClient client,
            String document,
            Map<String, @Nullable Object> variables,
            String cursorField,
            @Nullable String cursor) {
        var request = client.document(document).variables(variables);
        if (cursor != null) request.variable(cursorField, cursor);
        var response = request.execute().block(REQUEST_TIMEOUT);
        if (response == null || !response.isValid() || !response.getErrors().isEmpty())
            throw new ReadFailure("incomplete-page");
        return response;
    }

    public static Map<?, ?> graphField(ClientGraphQlResponse response, String path) {
        if (response.field(path).getValue() instanceof Map<?, ?> value) return value;
        throw new ReadFailure("incomplete-page");
    }

    public static Map<?, ?> field(Map<?, ?> source, String field) {
        if (source.get(field) instanceof Map<?, ?> value) return value;
        throw new ReadFailure("incomplete-page");
    }

    public static String string(Map<?, ?> source, String field) {
        if (source.get(field) instanceof String value && !value.isBlank()) return value;
        throw new ReadFailure("incomplete-page");
    }

    public static String body(Map<?, ?> node) {
        if (node.get("body") instanceof String text) return text;
        throw new ReadFailure("incomplete-page");
    }
}
