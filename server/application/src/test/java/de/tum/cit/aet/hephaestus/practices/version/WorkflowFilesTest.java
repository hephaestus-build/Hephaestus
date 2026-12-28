package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.assertj.core.util.Throwables;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

class WorkflowFilesTest extends BaseUnitTest {
    private static final String MANIFEST =
            "{\"format\":\"hephaestus.workflow/1\",\"name\":\"Hand-off\",\"runsTogether\":true,"
                    + "\"steps\":[{\"name\":\"read-linked-issue\",\"kind\":\"READ\",\"label\":\"Reading the linked issue\"}],"
                    + "\"practices\":{\"names-issue\":{\"itemKind\":\"scm.pull_request\",\"modelPurposes\":[\"check\"]}}}";
    private static final Map<String, String> FILES =
            Map.of("workflow.json", MANIFEST, "workflow.ts", "export {};\n", "prompts/check.md", "Prüfe.\n");

    private final JsonMapper json = JsonMapper.builder().build();
    private final WorkflowFiles packages = new WorkflowFiles(json);

    @Test
    void shouldDigestTheStoredTextsSoThatTheRunnerCanRepeatIt() {
        var checked = packages.check(FILES);
        // The SHA-256 of "16:prompts/check.md8:Prüfe.\n" and so on, computed outside Java.
        assertThat(checked.digest()).isEqualTo("337e106e01646a114ce041c44a37392b469dd3a6a5f3bd5dbe5b9fb8a37dd044");
        assertThat(checked.files()).isEqualTo(FILES);
        assertThat(checked.manifest().practices().get("names-issue"))
                .extracting(WorkflowManifest.Part::modelPurposes)
                .isEqualTo(List.of("check"));

        var otherLineEnds = packages.check(with("prompts/check.md", "Prüfe.\r\n"));
        assertThat(otherLineEnds.files()).isEqualTo(FILES);
        assertThat(otherLineEnds.digest()).isEqualTo(checked.digest());
        assertThat(packages.check(with("prompts/check.md", "Prüfe!\n")).digest())
                .isNotEqualTo(checked.digest());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refusedPackages")
    void shouldRefuse(String problem, Map<String, String> files, String message) {
        assertThatThrownBy(() -> packages.check(files))
                .isInstanceOf(InvalidInputException.class)
                .hasMessageContaining(message);
    }

    @Test
    void shouldKeepTheTextOfAWrongManifestOutOfTheException() {
        var refusal = catchThrowable(() ->
                packages.manifest(MANIFEST.replace("\"runsTogether\":true", "\"runsTogether\":\"planted-word\"")));

        // The stack trace has the message of each cause and of each suppressed exception.
        assertThat(refusal).isInstanceOf(InvalidInputException.class);
        assertThat(Throwables.getStackTrace(refusal)).doesNotContain("planted-word");
    }

    private static Stream<Arguments> refusedPackages() {
        return Stream.of(
                Arguments.of("a path outside", with("lib/../a.ts", ""), "A package holds only"),
                Arguments.of("a parent path", with("../workflow.ts", ""), "A package holds only"),
                Arguments.of("an absolute path", with("/lib/a.ts", ""), "A package holds only"),
                Arguments.of("a backslash", with("lib\\a.ts", ""), "A package holds only"),
                Arguments.of("an empty part", with("lib//a.ts", ""), "A package holds only"),
                Arguments.of("a line end in a path", with("lib/a.ts\n", ""), "A package holds only"),
                Arguments.of("another place", with("README.md", ""), "A package holds only"),
                Arguments.of("two cases", with(Map.of("lib/a.ts", "", "lib/A.ts", "")), "only in upper and lower case"),
                Arguments.of("a NUL", with("lib/a.ts", "a\0b"), "control characters"),
                Arguments.of("an escape character", with("lib/a.ts", "a\u001bb"), "control characters"),
                Arguments.of("half a surrogate pair", with("lib/a.ts", "\ud83d"), "invalid Unicode"),
                Arguments.of(
                        "a large package",
                        with(IntStream.range(0, 2)
                                .boxed()
                                .collect(Collectors.toMap(i -> "lib/" + i + ".ts", i -> "é".repeat(192 * 1024)))),
                        "Keep a package within 768"),
                Arguments.of(
                        "too many files",
                        with(IntStream.range(0, 62)
                                .boxed()
                                .collect(Collectors.toMap(i -> "lib/" + i + ".ts", i -> ""))),
                        "at most 64 files"),
                Arguments.of("no entry point", Map.of("workflow.json", MANIFEST), "needs workflow.json and"),
                Arguments.of("no manifest", Map.of("workflow.ts", ""), "needs workflow.json and"),
                manifest("no JSON", MANIFEST, "", "Correct workflow.json"),
                manifest("null", MANIFEST, "null", "Correct workflow.json"),
                manifest("text after it", MANIFEST, MANIFEST + "{}", "Correct workflow.json"),
                manifest("an unknown key", "{\"format\"", "{\"entry\":\"a.ts\",\"format\"", "Correct workflow.json"),
                manifest("a duplicate key", "{\"format\"", "{\"name\":\"A\",\"format\"", "Correct workflow.json"),
                manifest("a missing key", "\"runsTogether\":true,", "", "Correct workflow.json"),
                manifest("a null step", "[{\"name\"", "[null,{\"name\"", "Correct workflow.json"),
                manifest(
                        "text for a switch",
                        "\"runsTogether\":true",
                        "\"runsTogether\":\"false\"",
                        "Correct workflow.json"),
                manifest(
                        "a number for a switch",
                        "\"runsTogether\":true",
                        "\"runsTogether\":1",
                        "Correct workflow.json"),
                manifest("a number for a name", "\"Hand-off\"", "7", "Correct workflow.json"),
                manifest("a switch for a purpose", "[\"check\"]", "[true]", "Correct workflow.json"),
                manifest(
                        "reads, which only the practice definition has",
                        "[\"check\"]",
                        "[\"check\"],\"reads\":{\"contract\":\"3.2.0\",\"sources\":[]}",
                        "Correct workflow.json"),
                manifest("another format", "workflow/1", "workflow/2", "Set format to"),
                manifest("an escaped NUL", "Hand-off", "Hand\\u0000off", "for the name"),
                manifest("two lines", "Hand-off", "Hand\\noff", "for the name"),
                manifest("half an escaped pair", "Reading", "\\ud83d", "for the label"),
                manifest("a missing kind", "\"kind\":\"READ\",", "", "Correct workflow.json"),
                manifest("an unknown kind", "\"READ\"", "\"TOOL\"", "Set the kind"),
                manifest("space around a kind", "\"READ\"", "\" READ \"", "Set the kind"),
                manifest("a step name", "read-linked-issue", "Read_Issue", "step name"),
                manifest("a long step name", "read-linked-issue", "a".repeat(65), "step name"),
                manifest(
                        "a step twice",
                        "\"steps\":[",
                        "\"steps\":[{\"name\":\"read-linked-issue\",\"kind\":\"READ\",\"label\":\"A\"},",
                        "only once"),
                manifest("a practice key", "names-issue", "Names issue", "practice key"),
                manifest("a purpose twice", "[\"check\"]", "[\"check\",\"check\"]", "only once"),
                manifest("a purpose", "[\"check\"]", "[\"Check\"]", "model purpose"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    void shouldTakeOnlyAChildWorkflowWithAProgram(String problem, String step, String message) {
        var files = with(Map.of(
                "workflow.json",
                MANIFEST.replace(
                        "\"steps\":[", "\"steps\":[{\"name\":\"server-part\",\"label\":\"Server part\"," + step + "},"),
                "lib/review-part.ts",
                "export default 1;"));
        if (message.isEmpty())
            assertThat(packages.check(files).manifest().steps().getFirst().file())
                    .isEqualTo("lib/review-part.ts");
        else
            assertThatThrownBy(() -> packages.check(files))
                    .isInstanceOf(InvalidInputException.class)
                    .hasMessageContaining(message);
    }

    static Stream<Arguments> shouldTakeOnlyAChildWorkflowWithAProgram() {
        String child = "\"kind\":\"WORKFLOW\",\"file\":\"lib/review-part.ts\"";
        return Stream.of(
                Arguments.of("a child workflow", child, ""),
                Arguments.of("no file", "\"kind\":\"WORKFLOW\"", "Set file of the step server-part"),
                Arguments.of("a missing file", child.replace("review-part.ts", "missing.ts"), "Set file"),
                Arguments.of("the entry", child.replace("lib/review-part.ts", "workflow.ts"), "Set file"),
                Arguments.of("a file of a read", child.replace("WORKFLOW", "READ"), "Remove file"));
    }

    private static Arguments manifest(String problem, String from, String to, String message) {
        return Arguments.of(problem, with("workflow.json", MANIFEST.replace(from, to)), message);
    }

    private static Map<String, String> with(String path, String text) {
        return with(Map.of(path, text));
    }

    private static Map<String, String> with(Map<String, String> more) {
        var files = new HashMap<>(FILES);
        files.putAll(more);
        return files;
    }
}
