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
public class FileItemDescriptor implements ItemDescriptor, ItemDescriptor.RepositoryWork, ItemDescriptor.Child {
    @Override
    public List<ItemKind> ancestors() {
        return List.of(ScmItemEvents.REPOSITORY);
    }

    @Override
    public ItemKind kind() {
        return ScmItemEvents.FILE;
    }

    @Override
    public WorkWords words() {
        return new WorkWords("File", new Words("file", "files"), new Words("line", "lines"));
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
        return Set.of();
    }

    @Override
    public Set<Feature> repositoryFeatures() {
        return Set.of(Feature.FILES);
    }

    @Override
    public ItemEvidence evidence() {
        // The pinned tree supplies the file at its assigned path.
        return ItemEvidence.record("contracts/items/scm/file.schema.json", RepositoryTreeContentSource.KIND);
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
