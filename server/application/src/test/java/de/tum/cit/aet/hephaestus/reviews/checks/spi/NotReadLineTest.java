package de.tum.cit.aet.hephaestus.reviews.checks.spi;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class NotReadLineTest extends BaseUnitTest {
    private static Stream<Arguments> lines() {
        return Stream.of(
                Arguments.of(Map.of("a", List.of("HIDDEN", "IMAGE")), "Hidden layers and images were not read."),
                Arguments.of(Map.of("a", List.of()), "Part of the work was not read."),
                Arguments.of(Map.of("a", List.of("A_LATER_CODE")), "Part of the work was not read."),
                Arguments.of(
                        Map.of("a", List.of("IMAGE", "STAMP"), "b", List.of()),
                        "Images, stamps and other parts of the work were not read."),
                Arguments.of(Map.of("a", List.of("COMMENT_COUNT_UNKNOWN")), "Some messages may not have been read."),
                Arguments.of(
                        Map.of("a", List.of("COMMENT_COUNT_UNKNOWN"), "b", List.of("THREAD_NOT_STORED_WHOLE")),
                        "Some messages were not read."),
                Arguments.of(
                        Map.of("a", List.of("IMAGE", "LINKED_WORK_NOT_PROVEN_COMPLETE")),
                        "Images were not read. Some linked work may not have been read."));
    }

    @ParameterizedTest
    @MethodSource("lines")
    void shouldSayInPlainWordsWhatWasNotRead(Map<String, List<String>> partial, String line) {
        assertThat(NotReadLine.of(partial)).isEqualTo(line);
    }

    @Test
    void shouldSayNothingWhenNothingWasLeftOut() {
        assertThat(NotReadLine.of(Map.of())).isNull();
    }
}
