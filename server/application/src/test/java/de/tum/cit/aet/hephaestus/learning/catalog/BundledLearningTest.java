package de.tum.cit.aet.hephaestus.learning.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.dataformat.yaml.YAMLMapper;

@Tag("unit")
class BundledLearningTest {
    private static final String INDEX = """
        competencies:
          - key: testing
            name: Testing
            summary: Showing that a change works.
            icon: TestTube
            color: amber
            material: [{key: small-tests}, {key: fast-tests}]
        """;
    private static final String PAGE = """
        ---
        name: Small tests
        summary: Test one thing at a time.
        ---

        ## Why it helps

        ![A test](a-test.svg)
        """;
    private static final String PICTURE =
            "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 1 1\"><title>A</title></svg>";
    private static final Map<String, String> SMALL = Map.of("practice.md", PAGE, "a-test.svg", PICTURE);
    private static final Map<String, String> FAST =
            Map.of("practice.md", "---\nname: Fast tests\nsummary: Keep them fast.\n---\nThey run often.\n");

    @Test
    void shouldReadEveryEntryOfThisRelease() {
        var entries = new BundledLearning().entries();

        assertThat(entries.values()).extracting(BundledLearning.Entry::kind).contains(LearningKind.values());
        assertThat(entries.values())
                .filteredOn(entry -> entry.kind() == LearningKind.COMPETENCY)
                .allSatisfy(entry -> assertThat(entry.content().material())
                        .allSatisfy(
                                key -> assertThat(entry(entries, key).kind()).isEqualTo(LearningKind.PRACTICE)));
    }

    @Test
    void shouldReadTheHeadThePageAndThePicturesOfAFolder() {
        var entries = read(INDEX, Map.of("small-tests", SMALL, "fast-tests", FAST));

        assertThat(entries.keySet()).startsWith("testing");
        assertThat(entry(entries, "testing").content().material()).containsExactly("small-tests", "fast-tests");
        var text = entry(entries, "small-tests").content().text();
        assertThat(text.name()).isEqualTo("Small tests");
        assertThat(text.summary()).isEqualTo("Test one thing at a time.");
        assertThat(text.page()).startsWith("## Why it helps").endsWith("(a-test.svg)");
        assertThat(text.pictures())
                .singleElement()
                .satisfies(picture -> assertThat(picture.svg()).isEqualTo(PICTURE));
    }

    private static BundledLearning.Entry entry(Map<String, BundledLearning.Entry> entries, String key) {
        return Objects.requireNonNull(entries.get(key), key);
    }

    static Stream<Arguments> mistakes() {
        return Stream.of(
                Arguments.of(
                        "no folder",
                        INDEX,
                        Map.of("small-tests", SMALL),
                        "testing names fast-tests, which has no folder"),
                Arguments.of(
                        "named twice",
                        INDEX.replace("fast-tests", "small-tests"),
                        Map.of("small-tests", SMALL),
                        "testing names small-tests twice"),
                Arguments.of(
                        "no competency",
                        INDEX.replace(", {key: fast-tests}", ""),
                        Map.of("small-tests", SMALL, "fast-tests", FAST),
                        "No competency names the folder fast-tests"),
                Arguments.of(
                        "one key for both kinds",
                        INDEX.replace("key: testing", "key: fast-tests"),
                        Map.of("small-tests", SMALL, "fast-tests", FAST),
                        "A competency and a practice have the key fast-tests"),
                Arguments.of(
                        "picture that no page shows",
                        INDEX,
                        Map.of(
                                "small-tests",
                                SMALL,
                                "fast-tests",
                                Map.of("practice.md", FAST.get("practice.md"), "b.svg", PICTURE)),
                        "learning/practices/fast-tests: The page never shows the picture b.svg"),
                Arguments.of(
                        "picture with a script",
                        INDEX,
                        Map.of(
                                "small-tests",
                                Map.of("practice.md", PAGE, "a-test.svg", PICTURE.replace("title", "script")),
                                "fast-tests",
                                FAST),
                        "learning/practices/small-tests: "),
                Arguments.of(
                        "another field",
                        INDEX,
                        Map.of(
                                "small-tests",
                                Map.of(
                                        "practice.md",
                                        PAGE.replace("summary:", "group: x\nsummary:"),
                                        "a-test.svg",
                                        PICTURE),
                                "fast-tests",
                                FAST),
                        "holds only name and summary"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("mistakes")
    void shouldRefuseToStartWith(
            String mistake, String index, Map<String, Map<String, String>> folders, String reason) {
        assertThatThrownBy(() -> read(index, folders))
                .as(mistake)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(reason);
    }

    private static Map<String, BundledLearning.Entry> read(String index, Map<String, Map<String, String>> folders) {
        return new BundledLearning(YAMLMapper.builder().build().readTree(index), folders).entries();
    }
}
