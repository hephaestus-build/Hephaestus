package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.contract.ReadNeed;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

public record PinnedPractice(
        long practiceId,
        long practiceVersionId,
        PracticeDefinition definition,
        String reviewDigest,
        ReviewMethod method,
        PracticeLevel level) {
    /** A kind of work that this version reads at its level, and how much it needs it. */
    public record Read(SourceKind source, ReadNeed need) {}

    public List<Read> reads() {
        return definition.reads(level).sources().stream()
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

    public @Nullable String whyItMatters() {
        return definition.guidance().whyItMatters();
    }

    public boolean lineNotes() {
        return definition.lineNotes();
    }

    public @Nullable AboutRole about() {
        return definition.about();
    }

    public boolean checksMembers() {
        return level == PracticeLevel.MEMBER;
    }

    public boolean scans(ItemKind kind) {
        var scan = definition.scan();
        return scan != null && scan.itemKind().equals(kind);
    }

    public List<String> scanContext() {
        return Objects.requireNonNull(definition.scan()).context();
    }
}
