package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** A dataset can name a practice even when its historical results have no version. */
public record BundleMatch(
        List<ResearchPractice> practices, List<ResearchVersion> versions, Map<String, ShippedDefinition> shipped) {
    public BundleMatch {
        practices = List.copyOf(practices);
        versions = List.copyOf(versions);
        shipped = Map.copyOf(shipped);
    }

    /** The caller supplies only the origin of a practice in the export window. */
    public boolean sameCriteria(ResearchVersion version, @Nullable String slug) {
        var definition = slug == null ? null : shipped.get(slug);
        return definition != null
                && Objects.equals(definition.workflow(), version.workflow())
                && definition.reviewDigest().equals(version.reviewDigest());
    }

    public record ResearchPractice(long id, @Nullable String catalogSlug) {}

    /** The digest covers all paths and file contents. A workspace can name the same package differently. */
    public record Workflow(String practiceKey, String digest) {}

    public record ResearchVersion(
            long id,
            long practiceId,
            String reviewDigest,
            @Nullable Workflow workflow) {
        public boolean hasWorkflow() {
            return workflow != null;
        }
    }

    public record ShippedDefinition(
            String reviewDigest, String criteria, @Nullable Workflow workflow) {}
}
