package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.work.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventDefinition;
import de.tum.cit.aet.hephaestus.work.spi.ItemEvidence;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.ReviewCapabilities;
import de.tum.cit.aet.hephaestus.work.spi.ReviewLimitation;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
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
    public WorkWords words() {
        return new WorkWords("Repository", new Words("repository", "repositories"), new Words("file", "files"));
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
        return true;
    }

    @Override
    public Set<ItemKind> memberKinds() {
        return Set.of(
                ScmItemEvents.FILE, ScmItemEvents.PULL_REQUEST, ScmItemEvents.PULL_REQUEST_REVIEW, ScmItemEvents.ISSUE);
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
                Set.of(),
                Set.of(ScmItemEvents.FILE));
    }
}
