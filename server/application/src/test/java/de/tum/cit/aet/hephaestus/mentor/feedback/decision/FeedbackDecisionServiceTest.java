package de.tum.cit.aet.hephaestus.mentor.feedback.decision;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRequest;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.AgentActions;
import de.tum.cit.aet.hephaestus.delivery.action.LaneAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionAction;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionInput;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackDecisionReason;
import de.tum.cit.aet.hephaestus.delivery.spi.WorkDeliveryTarget;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackDeliveryPolicy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackGate;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackMarkListener;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.mentor.feedback.WorkCopyGenerationRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.command.CardCommandSettlement;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@Tag("unit")
class FeedbackDecisionServiceTest {

    final FeedbackRepository feedback = mock(FeedbackRepository.class);
    final FeedbackDecisionRepository decisions = mock(FeedbackDecisionRepository.class);
    final FeedbackBasisRepository basis = mock(FeedbackBasisRepository.class);
    final FeedbackCopyRepository copies = mock(FeedbackCopyRepository.class);
    final WorkDeliveryTarget deliveryTargets = mock(WorkDeliveryTarget.class);
    final WorkCopyGenerationRepository generations = mock(WorkCopyGenerationRepository.class);
    final AgentActions actions = mock(AgentActions.class);
    final FeedbackGate gate = mock(FeedbackGate.class);
    final PersonDataWriteFence privacy = mock(PersonDataWriteFence.class);
    final Instant now = Instant.EPOCH;
    final UUID id = UUID.randomUUID();
    final FeedbackDecisionService service = new FeedbackDecisionService(
            feedback,
            decisions,
            copies,
            Clock.fixed(now, ZoneOffset.UTC),
            gate,
            privacy,
            new FeedbackSendQueue(
                    actions,
                    new ObjectMapper(),
                    feedback,
                    copies,
                    mock(FeedbackVisibilityService.class),
                    mock(ConfigAuditPort.class),
                    Optional.empty(),
                    deliveryTargets,
                    basis,
                    generations,
                    new StaticListableBeanFactory().getBeanProvider(CardCommandSettlement.class)),
            mock(FeedbackMarkListener.class),
            mock(FeedbackDeliveryPolicy.class));
    Feedback row;

    @BeforeEach
    void setup() {
        when(privacy.holdForAccountWrite(anyLong())).thenReturn(true);
        when(deliveryTargets.find(1, 44)).thenReturn(Optional.of("github:123#31"));
        when(generations.next(anyLong(), anyLong(), any())).thenReturn(1);
        row = Feedback.builder()
                .id(id)
                .workspaceId(1)
                .reviewId(UUID.randomUUID())
                .itemId(44L)
                .developerId(2)
                .destination(FeedbackDestination.ON_WORK)
                .state(FeedbackState.READY)
                .body("Add a regression test.")
                .build();
        when(feedback.lockByIdAndWorkspaceId(id, 1)).thenReturn(Optional.of(row));
        when(decisions.save(any())).thenAnswer(a -> a.getArgument(0));
    }

    @Test
    void shouldRefuseNewDecisionTextDuringActorErasure() {
        when(privacy.holdForAccountWrite(3)).thenReturn(false);
        assertThatThrownBy(() -> service.decide(
                        1, id, 3, new FeedbackDecisionInput(FeedbackDecisionAction.WITHDRAW, null, "Withdraw this.")))
                .isInstanceOf(ResponseStatusException.class);
        verify(decisions, never()).save(any());
    }

    @Test
    void shouldRefuseApprovalAndRejectionBecauseApproveFirstEnded() {
        for (var action : List.of(FeedbackDecisionAction.APPROVE, FeedbackDecisionAction.REJECT)) {
            assertThatThrownBy(() -> service.decide(
                            1, id, 3, new FeedbackDecisionInput(action, FeedbackDecisionReason.INCORRECT, "No.")))
                    .isInstanceOf(InvalidInputException.class);
        }
        verify(decisions, never()).save(any());
        verify(actions, never()).enqueue(any());
    }

    private FeedbackDecision saved() {
        var captured = ArgumentCaptor.forClass(FeedbackDecision.class);
        verify(decisions).save(captured.capture());
        return captured.getValue();
    }

    @Test
    void shouldQueueCorrectionAgainstExistingReceiptsAfterWithdrawal() {
        when(copies.lockByFeedbackId(1, id))
                .thenReturn(List.of(FeedbackCopy.builder()
                        .id(UUID.randomUUID())
                        .state(FeedbackCopyState.POSTED)
                        .build()));
        var outcome = service.decide(
                1,
                id,
                3,
                new FeedbackDecisionInput(
                        FeedbackDecisionAction.WITHDRAW, FeedbackDecisionReason.OTHER, "Remove this guidance."));
        assertThat(outcome.state()).isEqualTo(FeedbackState.READY);
        assertThat(saved().getAction()).isEqualTo(FeedbackDecisionAction.WITHDRAW);
        var capture = ArgumentCaptor.forClass(ActionRequest.class);
        verify(actions).enqueue(capture.capture());
        assertThat(capture.getValue().kind()).isEqualTo(ActionKind.RETRACT_FEEDBACK);
    }

    @Test
    void shouldKeepAnUnsettledPostAheadOfCorrection() {
        when(actions.newestWithKeyPrefix(1L, "feedback:" + id + ":"))
                .thenReturn(Optional.of(new LaneAction(
                        UUID.randomUUID(),
                        ActionKind.DELIVER_FEEDBACK,
                        "feedback:" + id + ":1:POST",
                        ActionState.EXECUTING,
                        1,
                        true,
                        now,
                        null,
                        null,
                        now,
                        now)));
        when(copies.lockByFeedbackId(1, id))
                .thenReturn(List.of(
                        FeedbackCopy.builder().state(FeedbackCopyState.POSTED).build()));
        service.decide(1, id, 3, new FeedbackDecisionInput(FeedbackDecisionAction.WITHDRAW, null, "Withdraw it."));
        verify(actions, never()).enqueue(any());
    }
}
