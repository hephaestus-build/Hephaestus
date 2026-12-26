package de.tum.cit.aet.hephaestus.practices.contract;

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
        "AUTOMATIC,ON_WORK,true",
        "AUTOMATIC,PRACTICE_PAGE,true",
        "AUTOMATIC,CONVERSATION,true"
    })
    void shouldAllowADestinationUnaskedOnlyWhenTheModeSendsFeedbackThere(
            FeedbackMode mode, FeedbackDestination destination, boolean allowed) {
        assertThat(FeedbackPlaces.of(mode).allowsUnasked(destination)).isEqualTo(allowed);
    }

    @ParameterizedTest
    @CsvSource({
        "OFF, false, false, false",
        "OFF, true, false, false",
        "ON_REQUEST, false, false, false",
        "ON_REQUEST, true, false, false",
        "AUTOMATIC, false, false, false",
        "AUTOMATIC, true, false, true",
        "OFF, true, true, false",
        "ON_REQUEST, true, true, false",
        "AUTOMATIC, true, true, false"
    })
    void shouldAllowACommentOnlyForAnActiveAutomaticPracticeWithWorkCopies(
            FeedbackMode mode, boolean workCopyOn, boolean stopped, boolean allowed) {
        var places = stopped ? FeedbackPlaces.stopped(mode) : FeedbackPlaces.of(mode, workCopyOn);
        assertThat(places.allowsOnWork()).isEqualTo(allowed);
        assertThat(places.allowsUnasked(FeedbackDestination.ON_WORK)).isEqualTo(allowed);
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
    @CsvSource({"OFF,false", "ON_REQUEST,false", "AUTOMATIC,true"})
    void shouldCountOnlyASealThatReachesPeopleUnasked(FeedbackMode mode, boolean counts) {
        assertThat(FeedbackPlaces.of(mode).countsForGrowth()).isEqualTo(counts);
    }

    @ParameterizedTest
    @CsvSource({"OFF", "ON_REQUEST", "AUTOMATIC"})
    void shouldDropOnlyTheWorkWhenTheWorkCopyIsOff(FeedbackMode mode) {
        var on = FeedbackPlaces.of(mode, true);
        var off = FeedbackPlaces.of(mode, false);

        assertThat(on).isEqualTo(FeedbackPlaces.of(mode));
        assertThat(off.allowsUnasked(FeedbackDestination.ON_WORK)).isFalse();
        assertThat(off.destinations())
                .containsExactlyInAnyOrderElementsOf(on.destinations().stream()
                        .filter(destination -> destination != FeedbackDestination.ON_WORK)
                        .toList());
        assertThat(off.allowsUnasked(FeedbackDestination.PRACTICE_PAGE))
                .isEqualTo(on.allowsUnasked(FeedbackDestination.PRACTICE_PAGE));
        assertThat(off.allowsUnasked(FeedbackDestination.CONVERSATION))
                .isEqualTo(on.allowsUnasked(FeedbackDestination.CONVERSATION));
        assertThat(off.onlyOnRequest()).isEqualTo(on.onlyOnRequest());
    }

    @ParameterizedTest
    @CsvSource({"OFF,false", "ON_REQUEST,false", "AUTOMATIC,true"})
    void shouldCountAResultTheSameWhetherOrNotTheWorkCopyIsOff(FeedbackMode mode, boolean counts) {
        assertThat(FeedbackPlaces.of(mode, false).countsForGrowth()).isEqualTo(counts);
    }

    @Test
    void shouldReadEachPracticesModeFromItsEffectivePlaces() {
        FeedbackModeQuery query = (workspaceId, practiceIds) -> Map.of(
                1L, FeedbackPlaces.of(FeedbackMode.ON_REQUEST), 2L, FeedbackPlaces.of(FeedbackMode.AUTOMATIC, false));
        var modes = query.effectiveModes(7, List.of(1L, 2L, 3L));
        assertThat(modes).containsOnlyKeys(1L, 2L);
        assertThat(modes).containsEntry(1L, FeedbackMode.ON_REQUEST).containsEntry(2L, FeedbackMode.AUTOMATIC);
    }
}
