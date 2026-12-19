package de.tum.cit.aet.hephaestus.agentruns.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackHistoryEntry;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class HistoryCopiesTest extends BaseUnitTest {
    @Test
    void unavailableAuthorityNeverRecordsCopiedWords() {
        var recorder = mock(PersonDataCopyRecorder.class);
        assertThat(new HistoryCopies(recorder)
                        .record(new HistoryCopy(false, List.of(), List.of(1L), List.of(UUID.randomUUID()))))
                .isFalse();
        verifyNoInteractions(recorder);
    }

    @Test
    void copiesExactRetainedRepositoriesAndDependencies() {
        var recorder = mock(PersonDataCopyRecorder.class);
        var source = UUID.randomUUID();
        assertThat(new HistoryCopies(recorder).record(new HistoryCopy(true, List.of(), List.of(7L), List.of(source))))
                .isTrue();
        verify(recorder).recordRepository(7);
        verify(recorder).recordCopiedJob(source);
    }

    @Test
    void shouldNameEveryoneWhoseWordsTheReadPiecesHold() {
        var first = new PersonCopyIdentity("GITHUB", "https://github.com", "1", null);
        var second = new PersonCopyIdentity("GITHUB", "https://github.com", "2", null);

        assertThat(HistoryCopies.people(List.of())).isEmpty();
        assertThat(HistoryCopies.people(List.of(piece(true, true, first), piece(true, true, first, second))))
                .containsExactly(first, second);
    }

    /** Naming only some of the people would let an erasure keep words of the others. */
    @ParameterizedTest
    @CsvSource({"false,true", "true,false"})
    void shouldNameNobodyWhenOnePieceCannotNameItsPeople(boolean recorded, boolean authority) {
        var person = new PersonCopyIdentity("GITHUB", "https://github.com", "1", null);

        assertThat(HistoryCopies.people(List.of(piece(true, true, person), piece(recorded, authority))))
                .isNull();
    }

    private static FeedbackHistoryEntry piece(boolean recorded, boolean authority, PersonCopyIdentity... people) {
        var entry = mock(FeedbackHistoryEntry.class);
        lenient().when(entry.copiesRecorded()).thenReturn(recorded);
        lenient().when(entry.copyAuthorityComplete()).thenReturn(authority);
        lenient().when(entry.copiedIdentities()).thenReturn(List.of(people));
        return entry;
    }
}
