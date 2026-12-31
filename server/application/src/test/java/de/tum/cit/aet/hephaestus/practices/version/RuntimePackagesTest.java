package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.JsonNodeFactory;

@Tag("unit")
class RuntimePackagesTest {
    private final WorkflowVersionRepository versions = mock(WorkflowVersionRepository.class);
    private final RuntimePackages packages = new RuntimePackages(versions);

    @Test
    void shouldKeepModelRequirementsWhenPlanningShippedWorkflows() {
        assertThat(ShippedWorkflows.standard().meta().models()).containsExactly("judge");
        var files = new WorkflowFiles(JsonMapper.builder().build());
        var bundled = ShippedWorkflows.bundled();
        assertThat(files.check(Objects.requireNonNull(bundled.get("asks-answerable-questions")))
                        .meta()
                        .models())
                .containsExactly("reader", "judge");
        assertThat(files.check(Objects.requireNonNull(bundled.get("merges-only-after-approval")))
                        .meta()
                        .models())
                .isEmpty();
    }

    @Test
    void shouldTryAnUnadoptedVersionOnlyForItsOwnPracticeAndWorkspace() {
        var choice = mock(WorkflowVersionRepository.Selection.class);
        when(choice.getWorkflowKey()).thenReturn("demo");
        when(versions.active(1, 3)).thenReturn(Optional.of(choice));
        var source = JsonNodeFactory.instance.objectNode().put("source", "draft");
        source.putArray("dependencies");
        var published = new RuntimePackages.Published(8, "demo", source);
        when(versions.published(1, 8)).thenReturn(Optional.of(published));
        assertThat(packages.active(1, 3).version()).isEmpty();
        assertThat(packages.trial(1, 3, "demo", 8)).contains(published);
        assertThat(packages.trial(2, 3, "demo", 8)).isEmpty();
        assertThat(packages.trial(1, 3, "other", 8)).isEmpty();
        assertThat(packages.trial(1, 4, "demo", 8)).isEmpty();
    }

    @Test
    void shouldPinOnlyExactReferencesToPublishedDependenciesOfThisWorkspace() {
        var selected = mock(WorkflowVersionRepository.Selection.class);
        when(selected.getVersionId()).thenReturn(7L);
        when(versions.active(1, 3)).thenReturn(Optional.of(selected));
        var source = JsonNodeFactory.instance.objectNode().put("source", "main");
        var root = new RuntimePackages.Published(7, "root", source);
        var child = new RuntimePackages.Published(
                8, "child", JsonNodeFactory.instance.objectNode().put("source", "one"));
        when(versions.published(1, 7)).thenReturn(Optional.of(root));
        when(versions.publishedIn(2, Set.of(8L))).thenReturn(List.of(child));

        var dependencies = source.putArray("dependencies");
        dependencies.add(child.version());
        assertThat(packages.active(1, 3).version()).isEmpty();
        when(versions.publishedIn(1, Set.of(8L))).thenReturn(List.of(child));
        assertThat(packages.active(1, 3).version()).contains(root);

        dependencies.set(0, child.version().put("source", "extra"));
        assertThat(packages.active(1, 3).version()).isEmpty();
        dependencies.set(0, child.version().put("digest", "0".repeat(64)));
        assertThat(packages.active(1, 3).version()).isEmpty();
        dependencies.set(0, child.version().put("id", "invalid"));
        assertThat(packages.active(1, 3).version()).isEmpty();
        source.put("dependencies", "invalid");
        assertThat(packages.active(1, 3).version()).isEmpty();
    }
}
