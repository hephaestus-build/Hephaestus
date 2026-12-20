package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StorableTextTest extends BaseUnitTest {

    @Test
    void shouldKeepAPairOfSurrogatesAsOneCharacter() {
        assertThat(StorableText.isStorable("Fine \uD83D\uDE00 words")).isTrue();
    }

    /** One value for each shape: a lone high, a lone low, a reversed pair, a high at the end and a null character. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "a \uD83D b",
                "a \uDE00 b",
                "a \uDE00\uD83D b",
                "a \uD83D",
                "a \u0000 b",
            })
    void shouldRefuseTextThatTheStoreChangesOrRefuses(String text) {
        assertThat(StorableText.isStorable(text)).isFalse();
    }
}
