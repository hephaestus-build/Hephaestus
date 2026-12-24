package de.tum.cit.aet.hephaestus.platform.logging;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** The value masks themselves. {@link RedactionContractTest} covers them through the shipped encoder. */
@Tag("unit")
class CredentialMaskingCustomizerTest {

    private static final int LENGTH = 1024 * 1024;

    /** Far above the linear time on a busy runner, and far below the quadratic time, which is many minutes. */
    private static final Duration LIMIT = Duration.ofSeconds(30);

    /**
     * Every mask must take time linear in the text. A mask that rescans a run of its own characters from every start
     * position takes quadratic time and cannot finish these inputs within the limit.
     */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "|a",
                "|a1",
                "|eyJ",
                "eyJ|a",
                "|a:",
                "|x://",
                "https://|u",
                "https://u:|p",
                "Bearer|' '",
                "|glpat-",
                "|ghp_",
                "|xoxb-",
                "|&token="
            })
    void shouldMaskAVeryLongValueInLinearTimeWhenItRepeatsOneRulesCharacters(@Nullable String prefix, String unit) {
        String text = (prefix == null ? "" : prefix) + unit.repeat(LENGTH / unit.length()) + ".";
        assertTimeoutPreemptively(LIMIT, () -> CredentialMaskingCustomizer.maskCredentials(text));
    }

    /** The anchored JWT and URL rules start at the beginning of a run but mask the same text as before. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "1https://bot:secret@git.example.test|1https://***@git.example.test",
                "+git://bot:secret@git.example.test|+git://***@git.example.test",
                "a1b2://bot:secret@git.example.test|a1b2://***@git.example.test",
                "123://bot:secret@git.example.test|123://bot:secret@git.example.test",
                "https://bot@git.example.test|https://bot@git.example.test",
                "x-eyJhbGciOi.eyJzdWIi.c2ln|x-***",
                "eyJeyJ.eyJ.sig|***",
                "token eyJhbGciOi.eyJzdWIi. tail|token *** tail",
                "aeyJ.b.c|aeyJ.b.c",
                "eyJhbGciOi.eyJzdWIi|eyJhbGciOi.eyJzdWIi"
            })
    void shouldMaskTheSameTextWhenACredentialFollowsOtherCharactersOfItsRun(String text, String masked) {
        assertEquals(masked, CredentialMaskingCustomizer.maskCredentials(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {"plain words: a, b and c", "a:b:c", "x://y", "eyJ only"})
    void shouldLeaveTextWithoutACredentialUnchanged(String text) {
        assertEquals(text, CredentialMaskingCustomizer.maskCredentials(text));
    }
}
