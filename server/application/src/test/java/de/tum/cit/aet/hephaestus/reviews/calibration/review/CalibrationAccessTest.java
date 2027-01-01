package de.tum.cit.aet.hephaestus.reviews.calibration.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.ai.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowDrafts;
import de.tum.cit.aet.hephaestus.reviews.calibration.review.dto.CalibrationDTO;
import de.tum.cit.aet.hephaestus.reviews.calibration.review.dto.CalibrationDTO.WorkflowConversationViewDTO;
import de.tum.cit.aet.hephaestus.reviews.review.CalibrationTrials;
import de.tum.cit.aet.hephaestus.reviews.review.OpenCases;
import de.tum.cit.aet.hephaestus.reviews.runtime.TrialHistory;
import de.tum.cit.aet.hephaestus.reviews.runtime.TrialHistory.Report;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import jakarta.validation.Validator;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import tools.jackson.databind.json.JsonMapper;

/** An admin whose saved case is still there, and who may or may not open its work in the tool now. */
@Tag("unit")
class CalibrationAccessTest {
    private static final long WS = 3;
    private static final long ADMIN = 7;
    private static final UUID CASE = UUID.randomUUID();
    private static final UUID RUN = UUID.randomUUID();
    private static final UUID CONVERSATION = UUID.randomUUID();
    private static final String PATH = "[\"check\"]";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final CalibrationTrials trials = mock(CalibrationTrials.class);
    private final TrialHistory history = mock(TrialHistory.class);
    private final WorkflowConversations conversations = mock(WorkflowConversations.class);
    private final OpenCases open = mock(OpenCases.class);
    private final StandingWorkspaceAccess access = mock(StandingWorkspaceAccess.class);
    private final CalibrationOperations operations = new CalibrationOperations(
            mock(WorkflowDrafts.class),
            mock(WorkflowAdoption.class),
            trials,
            history,
            conversations,
            open,
            access,
            mock(WorkspaceAdminAssurance.class),
            mock(Validator.class),
            mock(RuntimeClient.class),
            JSON);

    @BeforeEach
    void setUp() {
        var token = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject(Long.toString(ADMIN))
                .jti(UUID.randomUUID().toString())
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(token));
        when(access.mayAdminister(WS, ADMIN)).thenReturn(true);
        var step = JSON.createObjectNode().put("state", "finished").put("attempt", 1);
        step.set("path", JSON.readTree(PATH));
        step.putObject("detail").put("id", "step");
        when(history.read(WS, ADMIN, RUN))
                .thenReturn(new Report(
                        UUID.randomUUID(),
                        RUN,
                        CASE,
                        Instant.EPOCH,
                        "review",
                        "2",
                        "digest",
                        JSON.createObjectNode().put("practiceVersion", "51"),
                        "COMPLETE",
                        Map.of("51/null/null", "MET"),
                        Map.of("51/null/null", "The description names the cup."),
                        List.of(step),
                        List.of(),
                        null));
        when(history.detail(eq(WS), eq(ADMIN), any(), eq(RUN), any())).thenReturn("the words of the step");
        when(conversations.savedCase(WS, ADMIN, CONVERSATION)).thenReturn(Optional.of(CASE));
        var view = new WorkflowConversationViewDTO(
                CONVERSATION,
                "review",
                CASE,
                null,
                "idle",
                1,
                List.of(new CalibrationDTO.MessageDTO(1, "assistant", "The cup is named.", "sent", null, null)));
        when(conversations.view(WS, ADMIN, CONVERSATION)).thenReturn(view);
        when(conversations.event(eq(WS), eq(ADMIN), eq(CONVERSATION), any(), any(), any()))
                .thenReturn(view);
    }

    @AfterEach
    void clearPrincipal() {
        SecurityContextHolder.clearContext();
    }

    private void opens(boolean opens) {
        when(open.among(any(), eq(WS), any())).thenReturn(opens ? Set.of(CASE) : Set.of());
    }

    @Test
    void shouldReportOnlyTheOutcomeWhenTheAdminCannotOpenTheWorkAnyMore() {
        var body = new CalibrationDTO.ReportDTO(RUN, PATH);
        opens(true);
        var read = operations.report(WS, ADMIN, body);
        assertThat(read.steps()).extracting(CalibrationDTO.StepDTO::detail).containsExactly("the words of the step");
        assertThat(read.pairs())
                .extracting(CalibrationDTO.PairDTO::after, CalibrationDTO.PairDTO::afterSummary)
                .containsExactly(tuple("MET", "The description names the cup."));

        opens(false);
        var closed = operations.report(WS, ADMIN, body);

        assertThat(closed.outcomes()).containsExactly("MET");
        assertThat(closed.steps()).isEmpty();
        assertThat(closed.pairs())
                .extracting(CalibrationDTO.PairDTO::after, CalibrationDTO.PairDTO::afterSummary)
                .containsExactly(tuple("MET", null));
        when(history.recent(WS, ADMIN, CASE, "51")).thenReturn(List.of(RUN));
        assertThat(operations.listCalibrationReports(WS, ADMIN, CASE, "51")).containsExactly(closed);
    }

    @Test
    void shouldStartNothingOnWorkThatTheAdminCannotOpenAnyMore() {
        opens(false);
        var key = UUID.randomUUID();

        assertThatThrownBy(() -> operations.tryVersion(
                        WS,
                        ADMIN,
                        new CalibrationDTO.TryVersionDTO(
                                "review", "2", CASE, "51", "full", null, null, null, null, key)))
                .isInstanceOf(EntityNotFoundException.class);
        for (var body : List.of(
                new CalibrationDTO.OpenDTO("review", CASE, null, key),
                new CalibrationDTO.OpenDTO("review", null, RUN, key)))
            assertThatThrownBy(() -> operations.open(WS, ADMIN, body)).isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> operations.steer(WS, ADMIN, new CalibrationDTO.SteerDTO(CONVERSATION, "Go on", key)))
                .isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(
                        () -> operations.resume(WS, ADMIN, new CalibrationDTO.WorkflowConversationRefDTO(CONVERSATION)))
                .isInstanceOf(EntityNotFoundException.class);

        verifyNoInteractions(trials);
        verify(conversations, never()).open(anyLong(), anyLong(), any());
        verify(conversations, never()).event(anyLong(), anyLong(), any(), any(), any(), any());
    }

    @Test
    void shouldStopASessionButHideItsMessagesWhenTheAdminCannotOpenTheWorkAnyMore() {
        var body = new CalibrationDTO.WorkflowConversationRefDTO(CONVERSATION);
        opens(true);
        assertThat(operations.conversation(WS, ADMIN, body).messages()).hasSize(1);

        opens(false);

        assertThat(operations.conversation(WS, ADMIN, body).messages()).isEmpty();
        assertThat(operations.stop(WS, ADMIN, body).messages()).isEmpty();
        verify(conversations).event(eq(WS), eq(ADMIN), eq(CONVERSATION), eq("stop"), any(), any());
    }
}
