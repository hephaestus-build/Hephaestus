package de.tum.cit.aet.hephaestus.context.integrations.outline.declaration;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ActivityWord;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkType;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Per-kind capability declaration for Outline. */
@Component
public class OutlineManifest implements SourceOperationManifest {
    private Optional<Reader> operations = Optional.empty();

    @Autowired(required = false)
    void operations(OutlineOperations reader) {
        operations = Optional.of(reader);
    }

    @Override
    public Optional<Reader> reader(ItemKind kind) {
        return DocumentEvents.DOCUMENT.equals(kind) ? operations : Optional.empty();
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public List<PlaceKind> placeKinds() {
        return List.of(
                new PlaceKind("WORKSPACE", new ItemDescriptor.Words("workspace", "workspaces"), Set.of()),
                new PlaceKind(
                        "COLLECTION",
                        new ItemDescriptor.Words("collection", "collections"),
                        Set.of("WORKSPACE"),
                        List.of(
                                new PlaceKind.Role("admin", "Manage"),
                                new PlaceKind.Role("read_write", "Can edit"),
                                new PlaceKind.Role("read", "View only"))),
                new PlaceKind("GROUP", new ItemDescriptor.Words("group", "groups"), Set.of("WORKSPACE")));
    }

    @Override
    public List<WorkType> workTypes() {
        return List.of(new WorkType(
                "document",
                DocumentEvents.DOCUMENT,
                List.of(WorkType.Status.open("unresolved", "Unresolved comments", WorkType.WaitsFor.AUTHOR))));
    }

    @Override
    public List<ActivityWord> activityWords() {
        return List.of(
                new ActivityWord(
                        "PUBLISHED",
                        DocumentEvents.DOCUMENT,
                        "published",
                        new ItemDescriptor.Words("published document", "published documents")),
                new ActivityWord(
                        "REVISED",
                        DocumentEvents.DOCUMENT,
                        "revised",
                        new ItemDescriptor.Words("revised document", "revised documents")));
    }

    @Override
    public ReviewContribution reviewContribution() {
        return new ReviewContribution(
                Set.of(DocumentEvents.DOCUMENT),
                Set.of(DocumentEvents.PUBLISHED, DocumentEvents.UPDATED, DocumentEvents.ARCHIVED),
                Map.of());
    }
}
