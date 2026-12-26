package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.practices.contract.PracticeLevel;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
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
}
