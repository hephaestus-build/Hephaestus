package de.tum.cit.aet.hephaestus.reviews.workflows.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.learning.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.learning.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import java.util.List;
import org.jspecify.annotations.Nullable;

public record PinnedPractice(
        long practiceId,
        long practiceVersionId,
        PracticeDefinition definition,
        String reviewDigest,
        ReviewMethod method) {
    /** A kind of work that this version reads, and how much it needs it. */
    public record Read(SourceKind source, ReadNeed need) {}

    public List<Read> reads() {
        return definition.reads().sources().stream()
                .map(read -> new Read(read.source(), read.need()))
                .toList();
    }

    public List<String> limits() {
        return definition.reviewedBy().limits().stream()
                .map(limit -> limit.description())
                .toList();
    }

    public String name() {
        return definition.name();
    }

    public String criteria() {
        return definition.criteria();
    }

    public boolean commentAtPlace() {
        return definition.commentAtPlace();
    }

    public @Nullable String whyItMatters() {
        return definition.guidance().whyItMatters();
    }

    public @Nullable AboutRole about() {
        return definition.about();
    }
}
