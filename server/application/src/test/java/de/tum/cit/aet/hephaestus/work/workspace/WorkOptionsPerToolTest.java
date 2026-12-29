package de.tum.cit.aet.hephaestus.work.workspace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capabilities;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.CapabilitiesFixture;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentItemDescriptor;
import de.tum.cit.aet.hephaestus.work.outline.manifest.OutlineManifest;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ReviewContractValidator;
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
        var handlers = List.of(
                handler(QUILLROOM, "publication"), handler(QUILLROOM, "revision"), handler(outline.kind(), "document"));
        var validator = new ReviewContractValidator(descriptors, handlers);
        assertThat(validator.validateContribution(editor)).isEmpty();
        assertThat(validator.validateContribution(outline)).isEmpty();

        var controller = new WorkOptionsController(
                mock(MemberWorkSources.class), new IntegrationManifestRegistry(List.of(editor, outline)), descriptors);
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

    private static EventHandler handler(IntegrationKind tool, String eventName) {
        var handler = mock(EventHandler.class);
        when(handler.tool()).thenReturn(tool.path());
        when(handler.eventName()).thenReturn(eventName);
        return handler;
    }

    private static final class Quillroom implements IntegrationManifest {
        @Override
        public IntegrationKind kind() {
            return QUILLROOM;
        }

        @Override
        public Capabilities capabilities() {
            return CapabilitiesFixture.declaring(Set.of(Capability.WEBHOOK_INGEST));
        }

        @Override
        public ItemDescriptor.Words nameFor(ItemDescriptor descriptor) {
            return new ItemDescriptor.Words("chapter", "chapters");
        }

        @Override
        public ReviewContribution reviewContribution() {
            return new ReviewContribution(
                    Set.of(DocumentEvents.DOCUMENT),
                    Map.of(DocumentEvents.PUBLISHED, Set.of("publication"), DocumentEvents.UPDATED, Set.of("revision")),
                    Map.of());
        }
    }
}
