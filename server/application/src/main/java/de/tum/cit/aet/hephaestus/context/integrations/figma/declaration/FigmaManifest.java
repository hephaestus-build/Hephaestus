package de.tum.cit.aet.hephaestus.context.integrations.figma.declaration;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ActivityWord;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkType;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileDescriptor;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileReader;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaReviewReader;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Plugin submissions work independently of the server connection (ADR 0185). */
@Component
public class FigmaManifest implements SourceOperationManifest {
    private Optional<Reader> boards = Optional.empty();
    private Optional<Reader> files = Optional.empty();

    // The declaration remains available when the server role is disabled.
    @Autowired(required = false)
    void register(FigmaReviewReader reader) {
        boards = Optional.of(reader);
    }

    @Autowired(required = false)
    void registerFiles(FigmaFileReader reader) {
        files = Optional.of(reader);
    }

    @Override
    public Optional<Reader> reader(ItemKind kind) {
        if (kind.isCapturedWork()) return boards;
        return FigmaFileDescriptor.FILE.equals(kind) ? files : Optional.empty();
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.FIGMA;
    }

    @Override
    public List<WorkType> workTypes() {
        return List.of(
                new WorkType("board", new ItemKind(ItemKind.CAPTURED_BOARD)),
                new WorkType("file", FigmaFileDescriptor.FILE));
    }

    @Override
    public List<ActivityWord> activityWords() {
        return List.of(new ActivityWord(
                "SUBMITTED",
                new ItemKind(ItemKind.CAPTURED_BOARD),
                "submitted",
                new ItemDescriptor.Words("submitted board", "submitted boards")));
    }

    @Override
    public Set<ItemKind> submittedKinds() {
        return Set.of(new ItemKind(ItemKind.CAPTURED_BOARD));
    }

    @Override
    public ReviewContribution reviewContribution() {
        return new ReviewContribution(Set.of(FigmaFileDescriptor.FILE), Set.of(FigmaFileDescriptor.UPDATED), Map.of());
    }
}
