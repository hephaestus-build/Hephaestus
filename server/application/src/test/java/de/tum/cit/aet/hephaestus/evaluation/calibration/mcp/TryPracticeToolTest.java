package de.tum.cit.aet.hephaestus.evaluation.calibration.mcp;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.McpWriteAccess;
import de.tum.cit.aet.hephaestus.evaluation.runs.PracticeTrialService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContextHolder;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** try_practice names what is wrong with its request key before it asks for a trial. */
@Tag("unit")
class TryPracticeToolTest {

    private static final long WORKSPACE = 10L;
    private static final long ACCOUNT = 7L;

    private final PracticeTrialService trials = mock(PracticeTrialService.class);
    private ValidatorFactory validation;
    private TryPracticeTool tool;

    @BeforeEach
    void connectAClient() {
        WorkspaceContextHolder.setContext(
                new WorkspaceContext(WORKSPACE, "workspace", "Workspace", null, null, Set.of()));
        SecurityContextHolder.getContext()
                .setAuthentication(new JwtAuthenticationToken(Jwt.withTokenValue("token")
                        .header("alg", "none")
                        .subject(Long.toString(ACCOUNT))
                        .build()));
        validation = Validation.buildDefaultValidatorFactory();
        var mapper = JsonMapper.builder().build();
        tool = new TryPracticeTool(
                trials,
                new McpTrialOutput(trials, mock(McpWriteAccess.class), mapper),
                mapper,
                validation.getValidator());
    }

    @AfterEach
    void disconnect() {
        WorkspaceContextHolder.clearContext();
        SecurityContextHolder.clearContext();
        validation.close();
    }

    @Test
    void shouldNameAMissingOrMalformedRequestKey() {
        var input = Map.<String, Object>of("practiceSlug", "name-trade-offs", "itemId", "7");
        assertThatThrownBy(() -> tool.call(input))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("requestKey");
        assertThatThrownBy(() ->
                        tool.call(Map.of("practiceSlug", "name-trade-offs", "itemId", "7", "requestKey", "1-1-1-1-1")))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("requestKey");
        verifyNoInteractions(trials);
    }
}
