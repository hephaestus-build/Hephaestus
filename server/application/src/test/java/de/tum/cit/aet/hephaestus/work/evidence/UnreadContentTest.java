package de.tum.cit.aet.hephaestus.work.evidence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class UnreadContentTest extends BaseUnitTest {

    /**
     * A kind is named by a whole word, singular or plural, in any case. The check is lexical: a sentence that says the
     * images were read still names them.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "IMAGE | 4 images were not read | true",
                "IMAGE | An Image was not read | true",
                "IMAGE | the photos on the board were not read | true",
                "IMAGE | the imagery of the team is strong | false",
                "IMAGE | no image of a persona is on the board; images were read | true",
                "MEDIA | a video and 2 GIFs were not read | true",
                "MEDIA | the social media campaign | false",
                "EMBED | 1 embedded page and a link preview were not read | true",
                "WIDGET | 3 widgets were not read | true",
                "WIDGET | the text on the board | false"
            })
    void shouldNameAKindOnlyByOneOfItsWholeWords(UnreadContent kind, String text, boolean named) {
        assertThat(kind.namedIn(text)).isEqualTo(named);
    }

    @Test
    void shouldReadOnlyItsOwnCodes() {
        assertThat(UnreadContent.of("IMAGE")).contains(UnreadContent.IMAGE);
        assertThat(UnreadContent.of("DRAWING")).isEmpty();
        assertThat(UnreadContent.of("STAMP")).isEmpty();
        assertThat(UnreadContent.of("HIDDEN")).isEmpty();
        assertThat(UnreadContent.of("NOT_PLACED")).isEmpty();
    }
}
