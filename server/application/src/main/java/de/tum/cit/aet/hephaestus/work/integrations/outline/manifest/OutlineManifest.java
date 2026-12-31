package de.tum.cit.aet.hephaestus.work.integrations.outline.manifest;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.spi.ActivityWord;
import de.tum.cit.aet.hephaestus.work.spi.Capabilities;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.PlaceKind;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.work.spi.WorkType;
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
                        new ItemDescriptor.Words("revision", "revisions")));
    }

    @Override
    public Capabilities capabilities() {
        return new Capabilities(
                Set.of(Capability.WEBHOOK_INGEST),
                Map.of(
                        Capability.TOKEN_REFRESH,
                        "Hephaestus cannot renew an Outline API key. A workspace admin replaces it.",
                        Capability.FEEDBACK_DELIVERY,
                        "Hephaestus only reads Outline documents.",
                        Capability.INLINE_FEEDBACK,
                        "Hephaestus only reads Outline documents.",
                        Capability.MESSAGING,
                        "Outline has no conversations."));
    }

    /**
     * No delivery lanes: Outline's API could take a document comment, but no {@code SummaryChannel}
     * implements it, so feedback lands on the Hephaestus surface instead.
     */
    @Override
    public ReviewContribution reviewContribution() {
        return new ReviewContribution(
                Set.of(DocumentEvents.DOCUMENT),
                Map.of(
                        DocumentEvents.PUBLISHED, Set.of("document"),
                        DocumentEvents.UPDATED, Set.of("document"),
                        DocumentEvents.ARCHIVED, Set.of("document")),
                Map.of());
    }
}
