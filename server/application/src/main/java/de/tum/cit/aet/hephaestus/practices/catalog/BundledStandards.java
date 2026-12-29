package de.tum.cit.aet.hephaestus.practices.catalog;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.contract.BundleMatch.ShippedDefinition;
import de.tum.cit.aet.hephaestus.practices.contract.BundleMatch.Workflow;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReviewDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Public criteria for matching a recorded review to the catalog shipped with this release. */
@Component
@ConditionalOnServerRole
public class BundledStandards {
    private final BundledPracticeCatalogLoader bundled;
    private final PracticeReviewDigest digest;
    private volatile @Nullable Map<String, ShippedDefinition> bundledStandards;

    BundledStandards(BundledPracticeCatalogLoader bundled, PracticeReviewDigest digest) {
        this.bundled = bundled;
        this.digest = digest;
    }

    /**
     * Slug → review digest and criteria of the definition this release ships. Read from the bundled
     * catalogue only, never from the effective catalogue, which instance overrides can change.
     */
    public Map<String, ShippedDefinition> bySlug() {
        Map<String, ShippedDefinition> known = bundledStandards;
        if (known == null) {
            Map<String, ShippedDefinition> computed = new LinkedHashMap<>();
            for (var entry : bundled.catalog().practices()) {
                var definition = entry.definition().definition();
                var folder = entry.definition().workflow();
                computed.put(
                        entry.slug(),
                        new ShippedDefinition(
                                digest.of(definition),
                                definition.criteria(),
                                folder == null ? null : new Workflow(folder.practice(), folder.digest())));
            }
            known = Map.copyOf(computed);
            bundledStandards = known;
        }
        return known;
    }
}
