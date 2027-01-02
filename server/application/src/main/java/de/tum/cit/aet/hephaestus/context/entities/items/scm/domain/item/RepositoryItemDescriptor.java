package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.context.entities.items.ReviewPart;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationRequirement;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewLimitation;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class RepositoryItemDescriptor implements ItemDescriptor, ItemDescriptor.RepositoryWork {
    @Override
    public ItemKind kind() {
        return ScmItemEvents.REPOSITORY;
    }

    @Override
    public Set<CopyCapability> copyCapabilities() {
        return Set.of();
    }

    @Override
    public boolean reviewable() {
        return false;
    }

    @Override
    public Set<Feature> repositoryFeatures() {
        return Set.of(Feature.FILES);
    }

    @Override
    public ItemEvidence evidence() {
        // The pinned tree holds the repository contents.
        return ItemEvidence.record("contracts/items/scm/repository.schema.json", RepositoryTreeContentSource.KIND);
    }

    @Override
    public ReviewCapabilities reviewCapabilities() {
        return new ReviewCapabilities(
                List.of(new ReviewLimitation(
                        "RUNTIME_BEHAVIOR_NOT_OBSERVED",
                        "Repository evidence does not establish behavior in a deployed runtime.")),
                List.of(),
                Set.of(),
                Set.of());
    }

    @Override
    public List<ReviewPart> reviewParts() {
        return List.of(TREE);
    }

    static final ReviewPart TREE = new ReviewPart(
            RepositoryTreeContentSource.KIND, "file", "Repository files and history", CitationRequirement.FORBIDDEN);
}
