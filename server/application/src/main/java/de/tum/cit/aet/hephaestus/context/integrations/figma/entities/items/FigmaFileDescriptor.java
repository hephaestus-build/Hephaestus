package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.ReviewPart;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersionScheme;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.OccasionKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.context.evidence.submission.adapter.CapturedBoardDescriptor;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class FigmaFileDescriptor implements ItemDescriptor {
    public static final ItemKind FILE = new ItemKind(FigmaSync.KIND);
    public static final ItemEventName UPDATED = new ItemEventName("figma.file.updated");
    static final SourceKind NODES = new SourceKind("design.file.node");
    private static final SourceKind COMMENTS = new SourceKind("design.file.comment");

    @Override
    public ItemKind kind() {
        return FILE;
    }

    @Override
    public WorkWords words() {
        return new WorkWords("Design", new Words("file", "files"), new Words("frame", "frames"), "Designs", List.of());
    }

    @Override
    public List<ItemEventDefinition> events() {
        return List.of(new ItemEventDefinition(
                UPDATED,
                "New version",
                ItemEventDefinition.Trigger.PROVIDER,
                ItemVersionScheme.CONTENT_DIGEST,
                true,
                true,
                OccasionKind.CONTINUING,
                ItemEventDefinition.Signal.VERSION,
                true));
    }

    @Override
    public Set<AboutRole> roles() {
        return Set.of(AboutRole.AUTHOR);
    }

    @Override
    public Set<CopyCapability> copyCapabilities() {
        return Set.of(CopyCapability.PRACTICE_PAGE, CopyCapability.CONVERSATION);
    }

    @Override
    public boolean reviewable() {
        return true;
    }

    @Override
    public ItemEvidence evidence() {
        return ItemEvidence.record("contracts/items/design/file.schema.json", NODES);
    }

    @Override
    public List<ReviewPart> reviewParts() {
        return List.of(
                CapturedBoardDescriptor.CONTENT,
                new ReviewPart(NODES, PartType.NODE.wire(), "Design pages, frames and what is on them", false),
                new ReviewPart(COMMENTS, PartType.COMMENT.wire(), "File comments", true));
    }

    @Override
    public ReviewCapabilities reviewCapabilities() {
        return new ReviewCapabilities(List.of(), List.of(), Set.of(), Set.of());
    }
}
