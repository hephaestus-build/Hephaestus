package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.clients.mcp.McpTool;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Calls an MCP tool as the request of its workspace does. The test sets the workspace context and the person. */
public final class McpToolCalls {
    private McpToolCalls() {}

    /** @return the structured content of a result that is no error */
    public static Object call(List<McpTool> tools, String name, Map<String, Object> arguments) {
        var tool = tools.stream()
                .filter(one -> one.definition().name().equals(name))
                .findFirst()
                .orElseThrow();
        var result = OrganizationJobs.workspace(
                        WorkspaceContextHolder.getContext().id())
                .call(() -> tool.call(arguments));
        assertThat(result.isError()).as("the tool's error").isNotEqualTo(true);
        return Objects.requireNonNull(result.structuredContent());
    }
}
