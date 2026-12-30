package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class WorkflowFilesTest extends BaseUnitTest {
    private static final String META = """
            export const meta = {
                // How the page groups the calls
                name: 'Review the work',
                phases: [{title: 'Read',},],
            };
            """;
    private static final String PROGRAM = META + "export default async () => 1;";
    private final WorkflowFiles packages = new WorkflowFiles(new JsonMapper());

    @Test
    void shouldReadMetadataWithoutRunningTheProgram() {
        var checked = packages.check(Map.of("workflow.ts", """
                import {phase} from "@hephaestus/workflow";
                """ + META + """
                export default async () => { phase("Read"); throw new Error("never run here"); };
                """));
        assertThat(checked.meta().name()).isEqualTo("Review the work");
        assertThat(checked.meta().models()).containsExactly("strong");
        assertThat(checked.meta().phases()).singleElement().satisfies(phase -> {
            assertThat(phase.title()).isEqualTo("Read");
            assertThat(phase.detail()).isNull();
        });
        assertThat(packages.meta(META.replace("phases:", "models: [], phases:")).models())
                .isEmpty();
    }

    @Test
    void shouldReadTheRuntimeMetadataInAPracticeFolder() {
        var checked = packages.check(Map.of("workflow.ts", """
            import type {Meta} from "@hephaestus/workflow";
            export const meta = {
                name: "Check tests", inputs: ["change"],
                roles: {reader: {kind: "language", required: true}},
            } satisfies Meta;
            export default async () => { throw new Error("never run here"); };
            """));
        assertThat(checked.meta().name()).isEqualTo("Check tests");
        assertThat(checked.meta().models()).containsExactly("reader");
    }

    @Test
    void shouldFreezeCalledFilesInTheDigest() {
        var authored = Map.of("workflow.ts", META + "export default async () => workflow('default');");
        var dependency = Map.of(
                "workflow.ts",
                PROGRAM,
                "lib/text.ts",
                "export const message = 'one';",
                "workflows/child/workflow.ts",
                PROGRAM);
        var checked = packages.check(authored, name -> dependency);
        assertThat(checked.files()).containsEntry("workflows/default/lib/text.ts", dependency.get("lib/text.ts"));
        assertThat(packages.check(authored, name -> Map.of("workflow.ts", PROGRAM))
                        .digest())
                .isNotEqualTo(checked.digest());
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "const quoted = /[\"'/]+/u;",
                "const quoted = (text: string) => { return /it's \\/ \"/u.test(text); };",
                "const half = total / 2; // it's a half",
                "const prompt = `It's a \"prompt`;",
                "const both = (a / b) / c; const text = 'a / b';"
            })
    void shouldFindTheExportAfterQuotesInOtherTokens(String line) {
        assertThat(packages.check(Map.of("workflow.ts", META + line + "\nexport default async () => 1;"))
                        .meta()
                        .name())
                .isEqualTo("Review the work");
    }

    @Test
    void shouldReadALongPrompt() {
        var prompt = "const prompt = `" + "Read each note. \\n".repeat(20_000) + "`;\n";
        assertThat(packages.check(Map.of("workflow.ts", META + prompt + "export default async () => prompt;"))
                        .files())
                .hasSize(1);
    }

    @ParameterizedTest
    @MethodSource("authorMistakes")
    void shouldLocateAnAuthorsMistake(String source, String message, int line) {
        assertThatThrownBy(() -> packages.check(Map.of("workflow.ts", source), name -> Map.of()))
                .isInstanceOfSatisfying(WorkflowFileProblem.class, error -> {
                    assertThat(error.file()).isEqualTo("workflow.ts");
                    assertThat(error.line()).isEqualTo(line);
                    assertThat(error.column()).isPositive();
                    assertThat(error).hasMessageContaining(message);
                });
    }

    static Stream<Arguments> authorMistakes() {
        return Stream.of(
                Arguments.of("export const meta = build();\nexport default () => 1;", "object literal", 1),
                Arguments.of(PROGRAM.replace("phases:", "unknown: true, phases:"), "unknown fields", 1),
                Arguments.of(PROGRAM.replace("phases:", "description: 'Read', phases:"), "unknown fields", 1),
                Arguments.of(PROGRAM.replace("phases:", "models: ['strong'], phases:"), "Leave models out", 1),
                Arguments.of(META, "default export", 1),
                Arguments.of("import fs from 'node:fs';\n" + PROGRAM, "Import @hephaestus/workflow", 1),
                Arguments.of(META + "export default () => phase('Missing');", "Choose a phase", 6),
                Arguments.of(META + "export default () => workflow('missing');", "workflow that exists", 6),
                Arguments.of(META + "export default () => workflow(name);", "literal name", 6),
                Arguments.of(PROGRAM + " ".repeat(PracticeFiles.MAX_BYTES), "768 KiB", 1));
    }
}
