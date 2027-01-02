package de.tum.cit.aet.hephaestus.reviews.workflows.spi;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** The published Learning version and the questions that the selected Workflow asks about it in a trial. */
public record PinnedPractice(
        long practiceId, long practiceVersionId, String name, Questions questions, ReviewMethod method) {

    public record Questions(
            long workflowVersionId, @Nullable AboutRole about, String text, String expectation, List<Read> reads) {
        public Questions {
            reads = List.copyOf(reads);
        }
    }

    /** A Workflow can require just one of the parts that a source supplies. */
    public record Read(SourceKind source, String section, boolean required) {}
}
