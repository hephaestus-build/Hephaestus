package de.tum.cit.aet.hephaestus.learning.entry.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.learning.LearningSource;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import java.util.HashMap;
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
        outcomes:
          - key: testing
            type: competency
            name: Testing
            summary: Showing that a change works.
            icon: TestTube
            color: amber
            helped-by: [write-a-test, small-tests, fast-tests]
          - key: write-a-test
            type: learning-outcome
            name: Write a test for a bug
            summary: So that it stays fixed.
            helped-by: [test-one-bug]
        helped-by:
          test-one-bug: [small-tests]
          fast-tests: [how-to-test]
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
    private static final String FAST_PAGE = "---\nname: Fast tests\nsummary: Keep them fast.\n---\nThey run often.\n";
    private static final Map<String, String> SMALL = Map.of("practice.md", PAGE, "a-test.svg", PICTURE);
    private static final Map<String, String> FAST = Map.of("practice.md", FAST_PAGE);

    private static final Map<String, Map<String, String>> FILES = Map.of(
            "resources/small-tests",
            SMALL,
            "resources/fast-tests",
            FAST,
            "resources/how-to-test",
            Map.of(
                    "guide.md",
                    "---\nname: How to test\nsummary: A start.\nweb-address: https://example.org/tests\n---\n"),
            "activities/test-one-bug",
            Map.of(
                    "activity.md",
                    "---\nname: Test one bug\nsummary: Pick one.\ndone-when: The test fails without the change.\n"
                            + "minutes: 30\n---\n"));

    private static Map<String, Map<String, String>> with(String path, Map<String, String> folder) {
        var files = new HashMap<>(FILES);
        files.put(path, folder);
        return files;
    }

    @Test
    void shouldReadEveryEntryOfThisRelease() {
        var entries = new BundledLearning().entries();

        assertThat(entries.values())
                .extracting(BundledLearning.Entry::type)
                .contains(LearningType.COMPETENCY, LearningType.PRACTICE);
    }

    @Test
    void shouldReadTheHeadThePageAndThePicturesOfAFolder() {
        var entries = read(INDEX, FILES);

        assertThat(entries.keySet()).startsWith("testing");
        assertThat(entry(entries, "testing").content().helpedBy())
                .containsExactly("write-a-test", "small-tests", "fast-tests");
        var text = entry(entries, "small-tests").content().text();
        assertThat(text.name()).isEqualTo("Small tests");
        assertThat(text.summary()).isEqualTo("Test one thing at a time.");
        assertThat(text.page()).startsWith("## Why it helps").endsWith("(a-test.svg)");
        assertThat(text.pictures())
                .singleElement()
                .satisfies(picture -> assertThat(picture.svg()).isEqualTo(PICTURE));
        assertThat(text.source()).isEqualTo(LearningSource.PAGE);

        var activity = entry(entries, "test-one-bug");
        assertThat(activity.type()).isEqualTo(LearningType.ACTIVITY);
        assertThat(activity.content().helpedBy()).containsExactly("small-tests");
        assertThat(activity.content().text().doneWhen()).isEqualTo("The test fails without the change.");
        assertThat(activity.content().text().minutes()).isEqualTo(30);
        assertThat(entry(entries, "how-to-test").type()).isEqualTo(LearningType.GUIDE);
        assertThat(entry(entries, "how-to-test").content().text().webAddress()).isEqualTo("https://example.org/tests");
    }

    private static BundledLearning.Entry entry(Map<String, BundledLearning.Entry> entries, String key) {
        return Objects.requireNonNull(entries.get(key), key);
    }

    static Stream<Arguments> mistakes() {
        return Stream.of(
                Arguments.of(
                        "no folder",
                        INDEX.replace("fast-tests]", "fast-tests, gone-tests]"),
                        FILES,
                        "testing names gone-tests, which does not exist"),
                Arguments.of(
                        "named twice",
                        INDEX.replace("small-tests, fast-tests", "small-tests, small-tests"),
                        FILES,
                        "helped-by names small-tests twice"),
                Arguments.of(
                        "helps with nothing",
                        INDEX.replace(", fast-tests]", "]"),
                        FILES,
                        "fast-tests helps with nothing"),
                Arguments.of(
                        "link that goes up",
                        INDEX.replace("fast-tests: [how-to-test]", "fast-tests: [how-to-test, test-one-bug]"),
                        FILES,
                        "test-one-bug cannot help with fast-tests"),
                Arguments.of(
                        "helpers of nothing",
                        INDEX + "  gone-tests: [how-to-test]\n",
                        FILES,
                        "helped-by names gone-tests"),
                Arguments.of(
                        "look of a learning outcome",
                        INDEX.replace("type: learning-outcome", "type: learning-outcome\n    icon: Star"),
                        FILES,
                        "write-a-test is no competency"),
                Arguments.of(
                        "unknown type",
                        INDEX.replace("type: learning-outcome", "type: skill"),
                        FILES,
                        "skill is no type"),
                Arguments.of(
                        "one key for two entries",
                        INDEX.replace("key: testing", "key: fast-tests"),
                        FILES,
                        "Two entries have the key fast-tests"),
                Arguments.of(
                        "folder without an entry",
                        INDEX,
                        with("resources/empty", Map.of("a.svg", PICTURE)),
                        "holds no entry"),
                Arguments.of(
                        "two entries in one folder",
                        INDEX,
                        with("resources/fast-tests", Map.of("practice.md", FAST_PAGE, "guide.md", PAGE)),
                        "learning/resources/fast-tests: The folder holds guide.md"),
                Arguments.of(
                        "picture that no page shows",
                        INDEX,
                        with("resources/fast-tests", Map.of("practice.md", FAST_PAGE, "b.svg", PICTURE)),
                        "learning/resources/fast-tests: The page never shows the picture b.svg"),
                Arguments.of(
                        "picture with a script",
                        INDEX,
                        with(
                                "resources/small-tests",
                                Map.of("practice.md", PAGE, "a-test.svg", PICTURE.replace("title", "script"))),
                        "learning/resources/small-tests: "),
                Arguments.of(
                        "another field",
                        INDEX,
                        with(
                                "resources/small-tests",
                                Map.of(
                                        "practice.md",
                                        PAGE.replace("summary:", "group: x\nsummary:"),
                                        "a-test.svg",
                                        PICTURE)),
                        "holds only name, summary"));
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
