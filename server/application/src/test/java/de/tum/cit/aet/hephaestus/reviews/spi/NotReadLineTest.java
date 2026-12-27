package de.tum.cit.aet.hephaestus.reviews.spi;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class NotReadLineTest extends BaseUnitTest {
    private static Stream<Arguments> lines() {
        return Stream.of(
                Arguments.of(List.of(List.of("HIDDEN", "IMAGE")), "Hidden layers and images were not read."),
                Arguments.of(List.of(List.of()), "Part of the work was not read."),
                Arguments.of(List.of(List.of("A_LATER_CODE")), "Part of the work was not read."),
                Arguments.of(
                        List.of(List.of("IMAGE", "STAMP"), List.of()),
                        "Images, stamps and other parts of the work were not read."),
                Arguments.of(List.of(List.of("COMMENT_COUNT_UNKNOWN")), "Some messages may not have been read."),
                Arguments.of(
                        List.of(List.of("COMMENT_COUNT_UNKNOWN"), List.of("THREAD_NOT_STORED_WHOLE")),
                        "Some messages were not read."),
                Arguments.of(
                        List.of(List.of("IMAGE", "LINKED_WORK_NOT_PROVEN_COMPLETE")),
                        "Images were not read. Some linked work may not have been read."));
    }

    @ParameterizedTest
    @MethodSource("lines")
    void shouldSayInPlainWordsWhatWasNotRead(List<List<String>> partial, String line) {
        assertThat(NotReadLine.of(partial)).isEqualTo(line);
    }

    @Test
    void shouldSayNothingWhenNothingWasLeftOut() {
        assertThat(NotReadLine.of(List.of())).isNull();
    }

    @Test
    void shouldNotShowThatAPersonRefusedAiProcessing() {
        assertThat(NotReadLine.of(List.of(List.of(SourceCaptureState.Available.WORDS_LEFT_OUT))))
                .isEqualTo(NotReadLine.of(List.of(List.of("THREAD_NOT_STORED_WHOLE"))));
    }
}
