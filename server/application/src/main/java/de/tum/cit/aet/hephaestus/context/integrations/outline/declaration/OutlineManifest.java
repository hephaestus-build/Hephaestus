package de.tum.cit.aet.hephaestus.context.integrations.outline.declaration;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Words;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ActivityWord;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item.OutlineKinds;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Per-kind capability declaration for Outline. */
@Component
public class OutlineManifest implements SourceOperationManifest {
    private Supplier<Optional<Reader>> operations = Optional::empty;

    @Autowired
    void configureReads(ObjectProvider<OutlineOperations> readers) {
        operations = () -> Optional.ofNullable(readers.getIfAvailable());
    }

    @Override
    public Optional<Reader> reader(ItemKind kind) {
        return DocumentEvents.DOCUMENT.equals(kind) ? operations.get() : Optional.empty();
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public List<PlaceKind> placeKinds() {
        return List.of(
                new PlaceKind("WORKSPACE", new Words("workspace", "workspaces"), Set.of()),
                new PlaceKind(
                        "COLLECTION",
                        new Words("collection", "collections"),
                        Set.of("WORKSPACE"),
                        List.of(
                                new PlaceKind.Role("admin", "Manage"),
                                new PlaceKind.Role("read_write", "Can edit"),
                                new PlaceKind.Role("read", "View only"))),
                new PlaceKind("GROUP", new Words("group", "groups"), Set.of("WORKSPACE")));
    }

    @Override
    public Map<String, Kind> kinds() {
        return OutlineKinds.KINDS;
    }

    @Override
    public List<ItemKind> listed() {
        return List.of(DocumentEvents.DOCUMENT);
    }

    @Override
    public List<ActivityWord> activityWords() {
        return List.of(
                new ActivityWord(
                        "PUBLISHED",
                        DocumentEvents.DOCUMENT,
                        "published",
                        new Words("published document", "published documents")),
                new ActivityWord(
                        "REVISED",
                        DocumentEvents.DOCUMENT,
                        "revised",
                        new Words("revised document", "revised documents")));
    }

    @Override
    public ReviewContribution reviewContribution() {
        return new ReviewContribution(Set.of(DocumentEvents.DOCUMENT), Map.of());
    }
}
