package de.tum.cit.aet.hephaestus.calibration.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.McpWriteAccess;
import de.tum.cit.aet.hephaestus.calibration.review.PracticeTrialService;
import de.tum.cit.aet.hephaestus.calibration.review.dto.StartTrialRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContextHolder;
import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** try_practice names the submitted version of a board so that a client never takes it for a practice version. */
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
    void shouldStartTheTrialOnTheSubmittedVersionThatTheClientNames() {
        UUID key = UUID.randomUUID();
        UUID submitted = UUID.randomUUID();
        var request = ArgumentCaptor.forClass(StartTrialRequestDTO.class);
        // The test reads only what the tool asks the service for, so the service stops there.
        when(trials.start(anyLong(), request.capture(), anyLong(), eq(key)))
                .thenThrow(new IllegalStateException("started"));

        assertThatThrownBy(() -> tool.call(Map.of(
                        "practiceSlug", "name-trade-offs",
                        "requestKey", key.toString(),
                        "practiceVersionId", "2641",
                        "itemId", "646639",
                        "submittedVersionId", submitted.toString())))
                .hasMessage("started");

        assertThat(request.getValue().versionId()).isEqualTo(submitted);
        assertThat(request.getValue().practiceVersionId()).isEqualTo("2641");
    }

    @Test
    void shouldNameTheSubmittedVersionWhenItRefusesAMalformedOne() {
        assertThatThrownBy(() -> tool.call(Map.of(
                        "practiceSlug",
                        "name-trade-offs",
                        "itemId",
                        "646639",
                        "requestKey",
                        UUID.randomUUID().toString(),
                        "submittedVersionId",
                        "1-1-1-1-1")))
                .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                    assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(refused.getReason()).contains("argument submittedVersionId ");
                });
        verifyNoInteractions(trials);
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

    @Test
    void shouldPublishTheSubmittedVersionUnderItsOwnName() {
        var properties = tool.definition().inputSchema().get("properties");

        assertThat(properties)
                .asInstanceOf(InstanceOfAssertFactories.map(String.class, Object.class))
                .containsKeys("submittedVersionId", "requestKey")
                .doesNotContainKey("versionId");
    }
}
