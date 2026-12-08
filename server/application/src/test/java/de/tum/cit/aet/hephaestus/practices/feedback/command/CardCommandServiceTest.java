package de.tum.cit.aet.hephaestus.practices.feedback.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.practices.feedback.Feedback;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackCardService;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.practices.feedback.decision.FeedbackDecisionService;
import de.tum.cit.aet.hephaestus.practices.feedback.dto.FeedbackCardDTO;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The person-data fence refuses a command before anything is written (CARD-COMMANDS § 6, {@code person-erased}). */
@Tag("unit")
class CardCommandServiceTest {

    final FeedbackCardService cards = mock(FeedbackCardService.class);
    final FeedbackDecisionService decisions = mock(FeedbackDecisionService.class);
    final CardCommandRepository commands = mock(CardCommandRepository.class);
    final PersonDataWriteFence privacy = mock(PersonDataWriteFence.class);
    final CardCommandService service = new CardCommandService(
            cards, mock(FeedbackRepository.class), decisions, commands, privacy, Clock.systemUTC());

    @Test
    void shouldRejectAPersonWhoseDataWasErasedAndWriteNothing() {
        UUID page = UUID.randomUUID();
        var row = Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(1)
                .developerId(2)
                .build();
        var card = new FeedbackCardDTO.NoCopy(mock(ItemRefDTO.class))
                .withCommands("revision", List.of(CardCommandKind.WITHDRAW), null);
        when(cards.read(1, page)).thenReturn(new FeedbackCardService.Read(card, 2, row));
        when(commands.findById(any())).thenReturn(Optional.empty());
        when(privacy.holdForAccountWrite(2)).thenReturn(false);

        assertThatThrownBy(() -> service.send(
                        1, page, new CardCommandRequest(UUID.randomUUID(), "revision", CardCommandKind.WITHDRAW, null)))
                .isInstanceOfSatisfying(
                        CardCommandRejectedException.class,
                        rejected -> assertThat(rejected.reason())
                                .isEqualTo(CardCommandRejectedException.Reason.PERSON_ERASED));
        verifyNoInteractions(decisions);
        verify(commands, never()).save(any());
    }
}
