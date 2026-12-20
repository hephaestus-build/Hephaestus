package de.tum.cit.aet.hephaestus.platform.web;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ReadableNameTest extends BaseUnitTest {

    @ParameterizedTest
    @ValueSource(
            strings = {
                "C",
                "Cups",
                "Ada  Lovelace",
                "Café Zürich",
                "Cafe\u0301", // a combining accent
                "Команда",
                "東京チーム",
                "팀 서울",
                "فريق القاهرة",
                "צוות",
                "नमस्ते",
                "🚀",
                "🚀 Launch",
                "👩\u200D🔧 repairs", // a joiner between two emoji
                "👩🏽\u200D💻", // after a skin tone
                "🏳\uFE0F\u200D🌈", // after the emoji presentation
                "🇩🇪 Team",
                "می\u200Cخواهم", // a non-joiner between Persian letters
                "क\u094D\u200Dष" // a joiner after the Devanagari virama
            })
    void shouldAcceptANameThatPeopleCanRead(String name) {
        assertThat(ReadableName.Validator.isReadable(name)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                " ",
                "\u00A0\u3000", // spaces that String.isBlank does not count
                // Direction overrides and embeddings
                "Cups\u202E",
                "\u202Dcups",
                "Cu\u202Aps",
                // Isolates
                "\u2066Cups\u2069",
                "Cups\u2067",
                // Zero-width and other format characters
                "Cu\u200Bps",
                "Cu\u200Cps", // a non-joiner between Latin letters
                "Cu\u200Dps",
                "\u0391\u200C\u03A9", // between Greek letters
                "\u041A\u200D\u043E", // between Cyrillic letters
                "東\u200C京", // between Han letters, where it shows nothing either
                "\u200CCups",
                "Cups\u200D",
                "می\u200C\u200Cخواهم", // two in a row
                "م\u200Cक", // between two scripts
                "🚀\u200D", // a joiner with no emoji after it
                "\u200D🚀",
                "Cups\u200E",
                "Cups\u200F",
                "\uFEFFCups",
                "Cu\u2060ps",
                "Cu\u2064ps",
                "Cu\u00ADps",
                "\u180ECups",
                "\u200B\u2060\uFEFF",
                // Control characters, line breaks and half a surrogate pair
                "Cup\u0000s",
                "Cup\ts",
                "Cup\ns",
                "Cup\u007Fs",
                "Cup\u0085s",
                "Cup\u2028s",
                "Cup\u2029s",
                "Cup\uD800s",
                // Letters that render as blank space
                "\u3164Cups",
                "Cups\u3164",
                "\u115F",
                "\u1160",
                "\uFFA0",
                "\u2800",
                "\u3164 \u2800"
            })
    void shouldRefuseANameThatHidesCharactersOrShowsNothing(String name) {
        assertThat(ReadableName.Validator.isReadable(name)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Cups", " Cups", "Cups\u00A0", "\u3000Cups\n"})
    void shouldTrimTheSpacesAroundAName(String name) {
        assertThat(ReadableName.Validator.trim(name)).isEqualTo("Cups");
    }
}
