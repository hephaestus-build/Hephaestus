package de.tum.cit.aet.hephaestus.evaluation.runs.mcp;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.accounts.clients.spi.McpWriteAccess;
import de.tum.cit.aet.hephaestus.evaluation.runs.CalibrationOperations;
import de.tum.cit.aet.hephaestus.evaluation.runs.TestCaseOperations;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** run_workflow_tests names what is wrong with its request key before it asks for a trial. */
@Tag("unit")
class RunWorkflowTestsToolTest {

    private static final long WORKSPACE = 10L;
    private static final long ACCOUNT = 7L;

    private final TestCaseOperations trials = mock(TestCaseOperations.class);
    private ValidatorFactory validation;
    private CalibrationTools.RunTests tool;

    @BeforeEach
    void connectAClient() {
        WorkspaceContextHolder.setContext(
                new WorkspaceContext(WORKSPACE, "workspace", "Workspace", null, null, Set.of()));
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("token")
                        .header("alg", "none")
                        .subject(Long.toString(ACCOUNT))
                        .jti(UUID.randomUUID().toString())
                        .build()));
        validation = Validation.buildDefaultValidatorFactory();
        var mapper = JsonMapper.builder().build();
        tool = new CalibrationTools.RunTests(new CalibrationTools(
                mock(CalibrationOperations.class),
                trials,
                mock(McpWriteAccess.class),
                validation.getValidator(),
                mapper));
    }

    @AfterEach
    void disconnect() {
        WorkspaceContextHolder.clearContext();
        SecurityContextHolder.clearContext();
        validation.close();
    }

    @Test
    void shouldNameAMissingOrMalformedRequestKey() {
        var input = new HashMap<String, Object>();
        input.put("workflow", "review");
        input.put("version", "2");
        input.put("cases", List.of());
        input.put("item", Map.of("practiceSlug", "name-trade-offs", "itemId", "7"));
        assertThatThrownBy(() -> tool.call(input))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("requestKey");
        input.put("requestKey", "1-1-1-1-1");
        assertThatThrownBy(() -> tool.call(input))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("requestKey");
        verifyNoInteractions(trials);
    }
}
