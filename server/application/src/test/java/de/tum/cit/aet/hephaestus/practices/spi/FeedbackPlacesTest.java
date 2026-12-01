package de.tum.cit.aet.hephaestus.practices.spi;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Where each feedback mode lets feedback appear without the person asking (ADR 0137 decisions 3, 4, 7 and 9). */
@Tag("unit")
class FeedbackPlacesTest {
    @ParameterizedTest
    @CsvSource({
        "OFF,ON_WORK,false",
        "OFF,PRACTICE_PAGE,false",
        "OFF,CONVERSATION,false",
        "ON_REQUEST,ON_WORK,false",
        "ON_REQUEST,PRACTICE_PAGE,false",
        "ON_REQUEST,CONVERSATION,false",
        "APPROVE_FIRST,ON_WORK,true",
        "APPROVE_FIRST,PRACTICE_PAGE,true",
        "APPROVE_FIRST,CONVERSATION,true",
        "AUTOMATIC,ON_WORK,true",
        "AUTOMATIC,PRACTICE_PAGE,true",
        "AUTOMATIC,CONVERSATION,true"
    })
    void shouldAllowADestinationUnaskedOnlyWhenTheModeSendsFeedbackThere(
            FeedbackMode mode, FeedbackDestination destination, boolean allowed) {
        assertThat(FeedbackPlaces.of(mode).allowsUnasked(destination)).isEqualTo(allowed);
    }

    @Test
    void shouldKeepAnOnRequestPracticeOnThePracticePageAndInConversationOnlyOnRequest() {
        var places = FeedbackPlaces.of(FeedbackMode.ON_REQUEST);
        assertThat(places.destinations())
                .containsExactlyInAnyOrder(FeedbackDestination.PRACTICE_PAGE, FeedbackDestination.CONVERSATION);
        assertThat(places.onlyOnRequest()).isTrue();
        assertThat(FeedbackPlaces.of(FeedbackMode.AUTOMATIC).destinations())
                .isEqualTo(EnumSet.allOf(FeedbackDestination.class));
    }

    @ParameterizedTest
    @CsvSource({"OFF,false", "ON_REQUEST,false", "APPROVE_FIRST,true", "AUTOMATIC,true"})
    void shouldCountOnlyASealThatReachesPeopleUnasked(FeedbackMode mode, boolean counts) {
        assertThat(FeedbackPlaces.of(mode).countsForGrowth()).isEqualTo(counts);
    }

    @Test
    void shouldReadEachPracticesPlacesFromItsEffectiveMode() {
        FeedbackModeQuery query =
                (workspaceId, practiceIds) -> Map.of(1L, FeedbackMode.ON_REQUEST, 2L, FeedbackMode.APPROVE_FIRST);
        var places = query.effectivePlaces(7, List.of(1L, 2L, 3L));
        assertThat(places).containsOnlyKeys(1L, 2L);
        assertThat(places)
                .containsEntry(1L, FeedbackPlaces.of(FeedbackMode.ON_REQUEST))
                .containsEntry(2L, FeedbackPlaces.of(FeedbackMode.APPROVE_FIRST));
    }
}
