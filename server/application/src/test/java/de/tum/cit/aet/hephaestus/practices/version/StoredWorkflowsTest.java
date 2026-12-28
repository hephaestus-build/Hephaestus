package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.practices.contract.WorkflowContentDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class StoredWorkflowsTest extends BaseUnitTest {
    @Test
    void shouldKeepOldFilesReadableAndRefuseToRunThem() {
        var json = new JsonMapper();
        var rows = mock(WorkflowVersionRepository.class);
        var packages = new StoredWorkflows(rows, new WorkflowFiles(json), json);
        var old = mock(WorkflowVersionRepository.Pinned.class);
        String files = """
                {"workflow.json":"Earlier manifest","workflow.ts":"export default async () => ({})"}
                """;
        when(old.getWorkflowKey()).thenReturn("check-the-work");
        when(old.getDigest()).thenReturn("f".repeat(64));
        when(old.getPracticeVersionId()).thenReturn(17L);
        when(old.getFiles()).thenReturn(files);
        when(rows.pinned(1L, Set.of(17L))).thenReturn(List.of(old));
        when(rows.files(1L, 3L)).thenReturn(Optional.of(files));

        var content =
                Objects.requireNonNull(packages.forVersions(1L, Set.of(17L)).get(17L));
        assertThat(content.state()).isEqualTo(WorkflowContentDTO.State.NEEDS_REWRITE);
        assertThat(content.meta()).isNull();
        assertThat(content.files()).containsEntry("workflow.json", "Earlier manifest");
        assertThat(packages.needsRewrite(1L, 17L)).isTrue();
        assertThatThrownBy(() -> packages.requireFit(
                        1L,
                        new ItemKind("scm.pull_request"),
                        DefinitionTestFixtures.definition(),
                        new WorkflowPin(3L, "check")))
                .isInstanceOf(InvalidInputException.class)
                .hasMessage(WorkflowContentDTO.REWRITE);
    }
}
