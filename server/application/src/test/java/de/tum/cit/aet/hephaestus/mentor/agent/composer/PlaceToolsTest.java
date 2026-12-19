package de.tum.cit.aet.hephaestus.mentor.agent.composer;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentor.spi.PlaceKind;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PlaceToolsTest {
    private static final List<String> ALL = List.of("check_package", "publish_package", "edit_own", "reply_on_work");

    @Test
    void shouldBindTheFourWorkToolsToAWorkPlaceAndNoneToAChannelThread() {
        assertThat(PlaceTools.of(PlaceKind.WORK_PLACE)).containsExactlyElementsOf(ALL);
        assertThat(PlaceTools.of(PlaceKind.CHANNEL_THREAD)).isEmpty();
    }

    @Test
    void shouldRefuseEveryWorkToolForAChannelThreadEvenWhenThePromptOffersIt() {
        for (var tool : ALL)
            assertThat(PlaceTools.refusal(PlaceKind.CHANNEL_THREAD, ALL, tool))
                    .isEqualTo("There is no tool named " + tool + "; this turn has no tools.");
    }

    @Test
    void shouldAllowOnlyAToolThatThePlaceBindsAndThePromptOffers() {
        var offered = List.of("check_package");

        assertThat(PlaceTools.refusal(PlaceKind.WORK_PLACE, offered, "check_package"))
                .isNull();
        assertThat(PlaceTools.refusal(PlaceKind.WORK_PLACE, offered, "publish_package"))
                .isEqualTo("There is no tool named publish_package; the tools of this turn are check_package.");
        assertThat(PlaceTools.refusal(PlaceKind.WORK_PLACE, List.of("check_package", "post_anywhere"), "post_anywhere"))
                .isEqualTo("There is no tool named post_anywhere; the tools of this turn are check_package.");
    }

    @Test
    void shouldNameTheSameDraftForTheSameCallAndAnotherForAnyChange() {
        String draft = PlaceTools.draftId("handoff", "[]", null, "check_package", "{\"a\":1}");

        assertThat(PlaceTools.draftId("handoff", "[]", null, "check_package", "{\"a\":1}"))
                .isEqualTo(draft)
                .hasSize(64);
        assertThat(List.of(
                        PlaceTools.draftId("other", "[]", null, "check_package", "{\"a\":1}"),
                        PlaceTools.draftId("handoff", "[1]", null, "check_package", "{\"a\":1}"),
                        PlaceTools.draftId("handoff", "[]", "context", "check_package", "{\"a\":1}"),
                        PlaceTools.draftId("handoff", "[]", null, "publish_package", "{\"a\":1}"),
                        PlaceTools.draftId("handoff", "[]", null, "check_package", "{\"a\":2}"),
                        // Moving text from one part to the next is another call, not the same bytes.
                        PlaceTools.draftId("handoff[", "]", null, "check_package", "{\"a\":1}")))
                .doesNotContain(draft)
                .doesNotHaveDuplicates();
    }
}
