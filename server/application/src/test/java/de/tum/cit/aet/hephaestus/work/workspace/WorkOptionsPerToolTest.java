package de.tum.cit.aet.hephaestus.work.workspace;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.work.integrations.outline.manifest.OutlineManifest;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.workspace.WorkOptionsDTO.WorkEventDTO;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class WorkOptionsPerToolTest extends BaseUnitTest {
    // Borrow a registration distinct from Outline. The test needs no new persisted provider value.
    private static final IntegrationKind QUILLROOM = IntegrationKind.FIGMA;

    @Test
    void shouldUseTheSameDocumentDescriptorForToolsWithDifferentEvents() {
        var editor = new Quillroom();
        var outline = new OutlineManifest();
        var descriptors = new ItemDescriptorRegistry(List.of(new DocumentItemDescriptor()));

        var controller = new WorkOptions(new IntegrationManifestRegistry(List.of(editor, outline)), descriptors);
        var chapter = controller.options(Map.of(QUILLROOM, List.of())).kinds().getFirst();
        assertThat(chapter.kind()).isEqualTo(DocumentEvents.DOCUMENT.value());
        assertThat(chapter.provider()).isEqualTo(QUILLROOM);
        assertThat(chapter.name().one()).isEqualTo("chapter");
        assertThat(chapter.part().one()).isEqualTo("section");
        assertThat(chapter.events())
                .extracting(WorkEventDTO::key)
                .containsExactly(DocumentEvents.PUBLISHED.value(), DocumentEvents.UPDATED.value());
        assertThat(chapter.onWork()).isEmpty();

        var document =
                controller.options(Map.of(outline.kind(), List.of())).kinds().getFirst();
        assertThat(document.name().one()).isEqualTo("document");
        assertThat(document.events()).extracting(WorkEventDTO::key).contains(DocumentEvents.ARCHIVED.value());
    }

    private static final class Quillroom implements IntegrationManifest {
        @Override
        public IntegrationKind kind() {
            return QUILLROOM;
        }

        @Override
        public ItemDescriptor.Words nameFor(ItemDescriptor descriptor) {
            return new ItemDescriptor.Words("chapter", "chapters");
        }

        @Override
        public ReviewContribution reviewContribution() {
            return new ReviewContribution(
                    Set.of(DocumentEvents.DOCUMENT),
                    Set.of(DocumentEvents.PUBLISHED, DocumentEvents.UPDATED),
                    Map.of());
        }
    }
}
