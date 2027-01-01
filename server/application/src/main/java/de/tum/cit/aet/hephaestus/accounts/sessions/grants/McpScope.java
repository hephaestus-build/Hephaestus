package de.tum.cit.aet.hephaestus.accounts.sessions.grants;

import java.util.Arrays;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.modulith.NamedInterface;

/**
 * The scopes of the workspace MCP endpoint (ADR 0110 decision 14). Each tool names one of them in its
 * {@code McpToolFor}.
 */
@NamedInterface("mcp-spi")
public enum McpScope {
    PRACTICES_READ("practices:read"),
    /** Includes {@link #PRACTICES_READ}. */
    PRACTICES_WRITE("practices:write"),
    /** Publish or use a practice version. A separate grant, even for a client that can change drafts. */
    PRACTICES_PUBLISH("practices:publish");

    private final String value;

    McpScope(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    private static Optional<McpScope> of(String value) {
        return Arrays.stream(values())
                .filter(scope -> scope.value.equals(value))
                .findFirst();
    }

    /** The known scopes in a space-separated list; an unknown one is not silently dropped by callers that check. */
    public static List<McpScope> parse(String scopes) {
        return Arrays.stream(scopes.trim().split(" +"))
                .filter(token -> !token.isEmpty())
                .map(McpScope::of)
                .flatMap(Optional::stream)
                .distinct()
                .toList();
    }

    public static String format(List<McpScope> scopes) {
        return scopes.stream().map(McpScope::value).collect(Collectors.joining(" "));
    }

    /** The given scopes with the ones that they include: every scope whose tools a client that holds them may call. */
    public static Set<McpScope> withIncluded(Collection<McpScope> scopes) {
        Set<McpScope> all = EnumSet.noneOf(McpScope.class);
        all.addAll(scopes);
        if (all.contains(PRACTICES_WRITE)) {
            all.add(PRACTICES_READ);
        }
        return all;
    }
}
