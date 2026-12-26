package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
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
