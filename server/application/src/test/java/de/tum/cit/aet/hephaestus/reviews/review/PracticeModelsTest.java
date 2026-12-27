package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

import de.tum.cit.aet.hephaestus.agentruns.spi.ModelKind;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class PracticeModelsTest extends BaseUnitTest {
    private static final String UNKNOWN = "MODEL_PURPOSE_UNKNOWN";
    private static final List<BoundModelSlot> BOUND = List.of(
            new BoundModelSlot("review", ModelKind.CHAT, null), new BoundModelSlot("chat", ModelKind.CHAT, null));

    static Stream<Arguments> names() {
        return Stream.of(
                arguments(List.of(), List.of(), null),
                arguments(List.of("review-agent"), List.of("review"), null),
                arguments(List.of("review-agent", "review-agent"), List.of("review"), null),
                arguments(List.of("image-reader"), List.of(), UNKNOWN),
                arguments(List.of("review-agent", "image-reader"), List.of("review"), UNKNOWN),
                arguments(List.of("image-reader", "review-agent"), List.of("review"), UNKNOWN),
                // The stored slot and another spelling are no purpose.
                arguments(List.of("review"), List.of(), UNKNOWN),
                arguments(List.of("Review-Agent"), List.of(), UNKNOWN),
                arguments(List.of(""), List.of(), UNKNOWN));
    }

    @ParameterizedTest
    @MethodSource("names")
    void shouldTakeTheModelsOfTheKnownPurposesAndBlockOnAnUnknownOne(
            List<String> names, List<String> slots, @Nullable String reason) {
        var models = PracticeModels.of(names);

        assertThat(models.from(BOUND)).extracting(BoundModelSlot::slot).isEqualTo(slots);
        assertThat(models.reason()).isEqualTo(reason);
    }
}
