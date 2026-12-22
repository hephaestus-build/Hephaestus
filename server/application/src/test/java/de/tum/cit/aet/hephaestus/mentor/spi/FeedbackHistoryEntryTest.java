package de.tum.cit.aet.hephaestus.mentor.spi;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.agentruns.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class FeedbackHistoryEntryTest extends BaseUnitTest {
    private static final long REPOSITORY = 7;
    private static final UUID REVIEW_JOB = UUID.randomUUID();

    @Test
    void shouldNameEveryoneWhoseWordsTheReadPiecesHold() {
        var first = new PersonCopyIdentity("GITHUB", "https://github.com", "1", null);
        var second = new PersonCopyIdentity("GITHUB", "https://github.com", "2", null);

        assertThat(FeedbackHistoryEntry.people(List.of())).isEmpty();
        assertThat(FeedbackHistoryEntry.people(List.of(piece(true, true, first), piece(true, true, first, second))))
                .containsExactly(first, second);
    }

    /** Naming only some of the people would let an erasure keep words of the others. */
    @ParameterizedTest
    @CsvSource({"false,true", "true,false"})
    void shouldNameNobodyWhenOnePieceCannotNameItsPeople(boolean recorded, boolean authority) {
        var person = new PersonCopyIdentity("GITHUB", "https://github.com", "1", null);

        assertThat(FeedbackHistoryEntry.people(List.of(piece(true, true, person), piece(recorded, authority))))
                .isNull();
    }

    /** An erasure finds a copy of the words through what the copy records, also when the record is incomplete. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldGiveACopyThePeopleTheRepositoriesAndTheReviewsOfThePiece(boolean authority) {
        var first = new PersonCopyIdentity("GITHUB", "https://github.com", "1", null);
        var second = new PersonCopyIdentity("GITHUB", "https://github.com", "2", null);

        assertThat(piece(true, authority, first, second).custody())
                .isEqualTo(new HistoryCustody(
                        authority, false, List.of(first, second), List.of(REPOSITORY), List.of(REVIEW_JOB)));
    }

    private static FeedbackHistoryEntry piece(boolean recorded, boolean authority, PersonCopyIdentity... people) {
        return new FeedbackHistoryEntry(
                UUID.randomUUID(),
                UUID.randomUUID(),
                null,
                1,
                FeedbackDestination.PRACTICE_PAGE,
                FeedbackState.DELIVERED,
                "words",
                Instant.EPOCH,
                Instant.EPOCH,
                List.of(),
                List.of(),
                List.of(),
                null,
                null,
                List.of(REVIEW_JOB),
                List.of(people),
                List.of(REPOSITORY),
                null,
                authority,
                null,
                true,
                recorded);
    }
}
