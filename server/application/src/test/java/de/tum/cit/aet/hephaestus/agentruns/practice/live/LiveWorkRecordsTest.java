package de.tum.cit.aet.hephaestus.agentruns.practice.live;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.runtime.SandboxLayout;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

// Live suites do not run in CI; validate their staged records against the runner schema here.
@Tag("unit")
class LiveWorkRecordsTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    @TempDir
    Path workspace;

    @Test
    void shouldStageThePullRequestInputsTheRunnerParsesWhenALiveTestStagesAReview() throws IOException {
        ObjectNode work = LiveWorkRecords.pullRequest("a".repeat(40), "Add login service", "", 10);

        JsonNode staged = staged("scm.pull_request", work);

        assertInputs(staged, "scm.pull_request", work);
    }

    @Test
    void shouldStageTheIssueInputsTheRunnerParsesWhenACriteriaCaseReviewsAnIssue() throws IOException {
        ObjectNode work = LiveWorkRecords.issue(PracticeCriteriaCaseFixtures.DEFAULT_TITLE, "");

        JsonNode staged = staged("scm.issue", work);

        assertInputs(staged, "scm.issue", work);
    }

    @Test
    void shouldIndexTheCapturedCheckoutWhenALiveTestStagesAChange() throws Exception {
        LiveRunnerWorkspace.stageCartChange(workspace);
        JsonNode manifest = LiveRunnerWorkspace.manifest(workspace, LiveRunnerWorkspace.capturedFiles());

        assertThat(manifest.path("contractVersion").asString()).isEqualTo(SandboxLayout.SOURCE_CONTRACT_VERSION);
        assertThat(manifest.path("files"))
                .extracting(file -> file.path("file").path("path").asString())
                .containsAll(LiveRunnerWorkspace.capturedFiles().keySet());
        assertThat(manifest.path("citableTexts"))
                .as("the change that a review reads, and the changed file that it quotes")
                .extracting(text -> text.path("path").asString())
                .contains(LiveCapturedTexts.CHANGE + "#/diff", "src/cart.ts");
    }

    @Test
    void shouldCaptureTheCheckoutOfTheSharedChangeWhenALiveTestStagesIt() throws Exception {
        LiveRunnerWorkspace.stageCartChange(workspace);

        JsonNode change = MAPPER.readTree(
                workspace.resolve(SandboxLayout.CONTEXT_PREFIX + "change.json").toFile());
        Path repo = workspace.resolve(SandboxLayout.REPO_MOUNT_RELATIVE);
        assertThat(Files.readString(repo.resolve(".git/HEAD")).strip())
                .isEqualTo(change.path("head_sha").asString());
        for (String file : LiveRunnerWorkspace.capturedFiles().keySet()) {
            assertThat(workspace.resolve(file)).as(file).exists();
        }
        assertThat(Files.readAllLines(repo.resolve("src/cart.ts")))
                .as("the added comments every model slot of the fixture reads")
                .filteredOn(line -> line.strip().startsWith("//"))
                .hasSize(5);
        assertThat(repo.resolve("lib/diff-parser.ts"))
                .as("what the fixture's agent searches for")
                .exists();
    }

    private static JsonNode staged(String kind, ObjectNode work) throws IOException {
        var definition =
                DefinitionTestFixtures.definition(new ItemKind(kind), "Live practice", "Review the work.", null);
        var input =
                LiveRunnerWorkspace.reviewInput(kind, work, Map.of("live-practice", MAPPER.valueToTree(definition)));
        return MAPPER.readTree(MAPPER.writeValueAsBytes(input));
    }

    private static void assertInputs(JsonNode staged, String kind, ObjectNode work) {
        assertThat(staged.path("kind").asString()).isEqualTo(kind);
        assertThat(staged.path("item")).isEqualTo(MAPPER.readTree(MAPPER.writeValueAsBytes(work)));
        assertThat(staged.path("budget").isNull()).isTrue();
        assertThat(staged.path("people").isArray()).isTrue();
        assertThat(staged.path("practices").path(0).path("people").isArray()).isTrue();
        assertThat(staged.path("scope").asString()).isEqualTo("ITEM");
        assertThat(staged.path("practices").path(0).path("key").asString()).isEqualTo("live-practice");
        assertThat(staged.path("practices").path(0).path("workflow").asString()).isEqualTo("default");
    }
}
