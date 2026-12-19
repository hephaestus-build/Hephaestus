package de.tum.cit.aet.hephaestus.mentor.practices.feedback.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackCardService;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackStoreService;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.decision.FeedbackDecisionService;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.dto.FeedbackCardDTO;
import de.tum.cit.aet.hephaestus.work.integration.core.api.ItemRefDTO;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** Rejections that an integration test cannot reach by its rows alone (CARD-COMMANDS § 6). */
@Tag("unit")
class CardCommandServiceTest {

    final FeedbackCardService cards = mock(FeedbackCardService.class);
    final FeedbackDecisionService decisions = mock(FeedbackDecisionService.class);
    final CardCommandRepository commands = mock(CardCommandRepository.class);
    final PersonDataWriteFence privacy = mock(PersonDataWriteFence.class);
    final CardCommandService service = new CardCommandService(
            cards,
            mock(FeedbackRepository.class),
            decisions,
            mock(FeedbackStoreService.class),
            commands,
            privacy,
            Clock.systemUTC());
    final UUID page = UUID.randomUUID();

    @BeforeEach
    void cardAllowsWithdraw() {
        ReflectionTestUtils.setField(service, "entityManager", mock(EntityManager.class));
        var row = Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .developerId(2)
                .build();
        var card = new FeedbackCardDTO.Posted(mock(ItemRefDTO.class), Instant.EPOCH, List.of(), List.of())
                .withCommands("revision", List.of(CardCommandKind.WITHDRAW), null);
        when(cards.read(1, page)).thenReturn(new FeedbackCardService.Read(card, 2, row));
        when(commands.findById(any())).thenReturn(Optional.empty());
    }

    @Test
    void shouldRejectAPersonWhoseDataWasErasedAndWriteNothing() {
        when(privacy.holdForAccountWrite(2)).thenReturn(false);

        assertRejected(CardCommandRejectedException.Reason.PERSON_ERASED);
        verifyNoInteractions(decisions);
        verify(commands, never()).insertPending(any(), anyLong(), any(), any(), any(), any());
    }

    /**
     * A request on another copy takes another lock and stores the same ID first; the rollback undoes the decision. Only
     * two transactions that both wait on the insert reach it, so this test stands in for the race.
     */
    @Test
    void shouldRejectAnOperationIdThatAConcurrentRequestOnAnotherCopyStoredFirst() {
        when(privacy.holdForAccountWrite(2)).thenReturn(true);
        when(commands.insertPending(any(), anyLong(), any(), any(), any(), any()))
                .thenReturn(0);

        assertRejected(CardCommandRejectedException.Reason.OPERATION_ID_REUSED);
    }

    private void assertRejected(CardCommandRejectedException.Reason reason) {
        assertThatThrownBy(() -> service.send(
                        1, page, new CardCommandRequest(UUID.randomUUID(), "revision", CardCommandKind.WITHDRAW, null)))
                .isInstanceOfSatisfying(
                        CardCommandRejectedException.class,
                        rejected -> assertThat(rejected.reason()).isEqualTo(reason));
    }
}
