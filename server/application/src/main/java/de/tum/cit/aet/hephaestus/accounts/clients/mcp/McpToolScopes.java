package de.tum.cit.aet.hephaestus.accounts.clients.mcp;

import de.tum.cit.aet.hephaestus.accounts.sessions.grants.McpScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.stereotype.Component;

/** The one scope that each tool of the endpoint needs, as its {@link McpToolFor} names it. */
@Component
@ConditionalOnServerRole
@ConditionalOnBooleanProperty("hephaestus.mcp.enabled")
class McpToolScopes implements McpOfferedScopes {

    private final Map<String, McpScope> byTool;

    McpToolScopes(List<McpTool> tools) {
        this.byTool = tools.stream()
                .collect(Collectors.toUnmodifiableMap(tool -> tool.definition().name(), McpToolScopes::declared));
    }

    private static McpScope declared(McpTool tool) {
        Class<?> type = AopUtils.getTargetClass(tool);
        McpToolFor handler = AnnotationUtils.findAnnotation(type, McpToolFor.class);
        if (handler == null) {
            throw new IllegalStateException(type.getSimpleName() + " declares no @McpToolFor, so it has no scope");
        }
        return handler.scope();
    }

    @Override
    public List<McpScope> offered() {
        return byTool.values().stream().distinct().sorted().toList();
    }

    /** The scope that a call of the tool needs; empty when no tool has the name. */
    Optional<McpScope> of(String tool) {
        return Optional.ofNullable(byTool.get(tool));
    }

    /**
     * Whether a client sees a practice tool. A client with a practice scope sees all practice tools, and its call
     * gets the challenge that names the missing scope.
     */
    boolean lists(String tool, Collection<McpScope> held) {
        return !held.isEmpty() && byTool.containsKey(tool);
    }
}
