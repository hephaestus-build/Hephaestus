package de.tum.cit.aet.hephaestus.context.evidence.submission.capture;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.Retention;
import de.tum.cit.aet.hephaestus.context.evidence.submission.document.SubmittedDraftReader;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;

@Tag("unit")
class CapturedWorkServiceTest {
    @Test
    void shouldRetireOnlyThisSendersEvidenceBeforeDeletingTheirVersions() {
        var captures = mock(CapturedWorkRepository.class);
        var versions = mock(CapturedVersionRepository.class);
        var removals = mock(Removals.class);
        var owners = mock(OwnerScope.class);
        var events = mock(ApplicationEventPublisher.class);
        var service = new CapturedWorkService(
                mock(SubmittedDraftReader.class),
                captures,
                versions,
                mock(CapturedVersionFacts.class),
                mock(WorkspaceLocks.class),
                mock(CapturingMembers.class),
                mock(BoardReviewGate.class),
                mock(PersonDataCopyFence.class),
                removals,
                owners,
                mock(ItemIndexService.class),
                events,
                new Retention(24, 90));
        var sender = mock(PersonAct.class);
        var board = UUID.randomUUID();
        when(owners.fromPrincipal(sender)).thenReturn(7L);
        when(removals.holdForAccount(7, Removals.AccountWrite.RECORD_UPDATE)).thenReturn(true);
        when(versions.findHeldBy(7))
                .thenReturn(List.of(held(101, board), held(101, board), held(102, UUID.randomUUID())));
        var erased = new SourceErased(1, SourceDependencies.boardSender(1, 101, 7));
        doThrow(new IllegalStateException("Retirement failed"))
                .doNothing()
                .when(events)
                .publishEvent(erased);
        assertThatThrownBy(() -> service.delete(sender, board)).isInstanceOf(IllegalStateException.class);
        verify(captures, never()).deleteVersions(1, 7, 101);

        service.delete(sender, board);
        var order = inOrder(events, captures);
        order.verify(events, times(2)).publishEvent(erased);
        order.verify(captures).deleteVersions(1, 7, 101);
        verifyNoMoreInteractions(events, captures);
    }

    private static CapturedVersionRepository.Held held(long id, UUID board) {
        return new CapturedVersionRepository.Held(
                1,
                id,
                board,
                UUID.randomUUID(),
                ItemKind.CAPTURED_BOARD,
                "Unpublished note",
                "PART_OF_PAGE",
                Instant.EPOCH,
                Instant.EPOCH.plusSeconds(60),
                true);
    }
}
