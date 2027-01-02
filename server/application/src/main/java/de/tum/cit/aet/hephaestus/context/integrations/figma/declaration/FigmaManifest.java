package de.tum.cit.aet.hephaestus.context.integrations.figma.declaration;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Declared;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Help;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Kind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Words;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ActivityWord;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileDescriptor;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaFileReader;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaKinds;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigmaReviewReader;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/** Plugin submissions work independently of the server connection (ADR 0185). */
@Component
public class FigmaManifest implements SourceOperationManifest {
    /** A board that a member sent for a review. No connection reads it, and no event and no person is known of it. */
    private static final Map<String, Kind> KINDS = Map.of(
            FigmaFileDescriptor.FILE.value(),
            Objects.requireNonNull(FigmaKinds.FILES.get(FigmaFileDescriptor.FILE.value())),
            ItemKind.CAPTURED_BOARD,
            new Kind(
                    "design",
                    new Words("board", "boards"),
                    new Help("Read the board as the member sent it.", "A submitted board is not searched."),
                    Map.of(PartType.NODE, Declared.text("One element of the board.")),
                    Map.of()));

    private Supplier<Optional<Reader>> boards = Optional::empty;
    private Supplier<Optional<Reader>> files = Optional::empty;

    // The declaration remains available when the server role is disabled.
    @Autowired
    void configureReads(ObjectProvider<FigmaReviewReader> boards, ObjectProvider<FigmaFileReader> files) {
        this.boards = () -> Optional.ofNullable(boards.getIfAvailable());
        this.files = () -> Optional.ofNullable(files.getIfAvailable());
    }

    @Override
    public Optional<Reader> reader(ItemKind kind) {
        if (kind.isCapturedWork()) return boards.get();
        return FigmaFileDescriptor.FILE.equals(kind) ? files.get() : Optional.empty();
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.FIGMA;
    }

    @Override
    public Map<String, Kind> kinds() {
        return KINDS;
    }

    @Override
    public List<ItemKind> listed() {
        return List.of(new ItemKind(ItemKind.CAPTURED_BOARD), FigmaFileDescriptor.FILE);
    }

    @Override
    public List<ActivityWord> activityWords() {
        return List.of(new ActivityWord(
                "SUBMITTED",
                new ItemKind(ItemKind.CAPTURED_BOARD),
                "submitted",
                new Words("submitted board", "submitted boards")));
    }

    @Override
    public Set<ItemKind> submittedKinds() {
        return Set.of(new ItemKind(ItemKind.CAPTURED_BOARD));
    }

    @Override
    public ReviewContribution reviewContribution() {
        return new ReviewContribution(Set.of(FigmaFileDescriptor.FILE), Map.of());
    }
}
