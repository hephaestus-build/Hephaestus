package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.util.List;
import java.util.Objects;

public record PinnedPractice(
        long practiceId,
        long practiceVersionId,
        PracticeDefinition definition,
        String reviewDigest,
        ReviewMethod method,
        PracticeLevel level) {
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
