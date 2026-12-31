package de.tum.cit.aet.hephaestus.work.integrations.figma.manifest;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.integrations.figma.FigmaReviewReader;
import de.tum.cit.aet.hephaestus.work.spi.ActivityWord;
import de.tum.cit.aet.hephaestus.work.spi.Capabilities;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.work.spi.WorkType;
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

    // The declaration remains available when the server role is disabled.
    @Autowired(required = false)
    void register(FigmaReviewReader reader) {
        boards = Optional.of(reader);
    }

    @Override
    public Optional<Reader> reader(ItemKind kind) {
        return kind.isCapturedWork() ? boards : Optional.empty();
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.FIGMA;
    }

    @Override
    public List<WorkType> workTypes() {
        return List.of(new WorkType("board", new ItemKind(ItemKind.CAPTURED_BOARD)));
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
    public Capabilities capabilities() {
        return new Capabilities(
                Set.of(),
                Map.of(
                        Capability.WEBHOOK_INGEST,
                        "A person submits each selection, so Figma reports no changes.",
                        Capability.TOKEN_REFRESH,
                        "Hephaestus stores no Figma token for a workspace.",
                        Capability.FEEDBACK_DELIVERY,
                        "Feedback appears in the plugin. The file can hold a button and a source key, but no feedback.",
                        Capability.INLINE_FEEDBACK,
                        "A Figma selection has no lines to comment on.",
                        Capability.MESSAGING,
                        "Figma has no conversations."));
    }

    @Override
    public Set<ItemKind> submittedKinds() {
        return Set.of(new ItemKind(ItemKind.CAPTURED_BOARD));
    }

    @Override
    public ReviewContribution reviewContribution() {
        return ReviewContribution.none();
    }
}
