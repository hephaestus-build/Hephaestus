package de.tum.cit.aet.hephaestus.work.integrations.figma;

import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.work.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class FigmaFileDescriptor implements ItemDescriptor {
    public static final ItemKind FILE = new ItemKind(FigmaSync.KIND);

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
        return List.of();
    }

    @Override
    public Set<AboutRole> roles() {
        return Set.of();
    }

    @Override
    public Set<CopyCapability> copyCapabilities() {
        return Set.of();
    }

    @Override
    public boolean reviewable() {
        // A linked frame informs a review of the change. The file itself does not start a review.
        return false;
    }

    @Override
    public ItemEvidence evidence() {
        return ItemEvidence.record("contracts/items/design/file.schema.json", new SourceKind("work.part"));
    }

    @Override
    public ReviewCapabilities reviewCapabilities() {
        return new ReviewCapabilities(List.of(), List.of(), Set.of(), Set.of());
    }
}
