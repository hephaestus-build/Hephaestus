package de.tum.cit.aet.hephaestus.work.integrations.figma;

import de.tum.cit.aet.hephaestus.work.evidence.ReviewPart;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventName;
import de.tum.cit.aet.hephaestus.work.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersionScheme;
import de.tum.cit.aet.hephaestus.work.spi.OccasionKind;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.work.submission.adapter.CapturedBoardDescriptor;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class FigmaFileDescriptor implements ItemDescriptor {
    public static final ItemKind FILE = new ItemKind(FigmaSync.KIND);
    public static final ItemEventName UPDATED = new ItemEventName("figma.file.updated");
    static final SourceKind PAGES = new SourceKind("design.file.pages");
    private static final SourceKind METADATA = new SourceKind("design.file.metadata");
    private static final SourceKind FRAME = new SourceKind("design.file.frame");
    private static final SourceKind IMAGE = new SourceKind("design.file.image");
    private static final SourceKind COMMENTS = new SourceKind("design.file.comments");
    private static final SourceKind VERSIONS = new SourceKind("design.file.versions");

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
                ItemEventDefinition.Signal.VERSION));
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
        return ItemEvidence.record("contracts/items/design/file.schema.json", PAGES);
    }

    @Override
    public List<ReviewPart> reviewParts() {
        return List.of(
                CapturedBoardDescriptor.CONTENT,
                new ReviewPart(PAGES, "pages", "Design pages and frames", false),
                new ReviewPart(METADATA, "metadata", "File name and version", false),
                new ReviewPart(FRAME, "frame", "Frame contents", false),
                new ReviewPart(IMAGE, "image", "Frame image", false),
                new ReviewPart(COMMENTS, "comments", "File comments", true),
                new ReviewPart(VERSIONS, "versions", "File versions", true));
    }

    @Override
    public ReviewCapabilities reviewCapabilities() {
        return new ReviewCapabilities(List.of(), List.of(), Set.of(), Set.of());
    }
}
