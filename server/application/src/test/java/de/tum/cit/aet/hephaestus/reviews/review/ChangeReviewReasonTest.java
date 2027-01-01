package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ChangeReviewReasonTest extends BaseUnitTest {
    @ParameterizedTest
    @CsvSource({
        "WITHHELD,NO_ACTIVE_PRACTICE,NO_MATCHING_PRACTICE",
        "WITHHELD,MEMBER_AI_DECLINED,WITHHELD",
        "WITHHELD,PERSON_DATA_ERASED,WITHHELD",
        "WAITING,CONSENT_WITHHELD,WAITING",
        "WITHHELD,BOT_AUTHOR,BOT",
        "WITHHELD,ITEM_CLOSED,ITEM_CLOSED",
        "WITHHELD,ALREADY_CURRENT,ALREADY_CURRENT"
    })
    void explainsWhatHappenedWithoutDisclosingAnotherPersonsChoices(
            String state, String occasion, ChangeReviewReason expected) {
        var row =
                new LastChangeReviewRepository.Decision(3, Instant.EPOCH, "opened", occasion, state, null, null, false);
        assertThat(ChangeReviewReason.of(row)).isEqualTo(expected);
        assertThat(expected.explanation().text()).isNotBlank();
    }

    @Test
    void explainsAnUnconfirmedStartEvenWhenTheReviewExists() {
        var row = new LastChangeReviewRepository.Decision(
                3, Instant.EPOCH, "opened", null, "STARTED", UUID.randomUUID(), "PARTIAL", true);
        assertThat(ChangeReviewReason.of(row)).isEqualTo(ChangeReviewReason.START_UNCONFIRMED);
        assertThat(ChangeReviewReason.START_UNCONFIRMED.explanation().text()).isNotBlank();
    }

    @Test
    void showsTheActualReviewInsteadOfAnEarlierWait() {
        var row = new LastChangeReviewRepository.Decision(
                3, Instant.EPOCH, "new_version", "QUIET_WINDOW", "WAITING", UUID.randomUUID(), "RUNNING", false);
        assertThat(ChangeReviewReason.of(row)).isNull();
    }
}
