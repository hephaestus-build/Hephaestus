package de.tum.cit.aet.hephaestus.practices;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.curated.BundledPracticeCatalogLoader;
import java.util.LinkedHashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** Public criteria for matching a recorded review to the catalog shipped with this release. */
@Service
@ConditionalOnServerRole
public class BundledStandards {
    public record Standard(String reviewDigest, String criteria) {}

    private final BundledPracticeCatalogLoader bundled;
    private final PracticeReviewDigest digest;
    private volatile @Nullable Map<String, Standard> bundledStandards;

    BundledStandards(BundledPracticeCatalogLoader bundled, PracticeReviewDigest digest) {
        this.bundled = bundled;
        this.digest = digest;
    }

    /**
     * Slug → review digest and criteria of the definition this release ships. Read from the bundled
     * catalogue only, never from the effective catalogue, which instance overrides can change. Scripts
     * are not taken.
     */
    public Map<String, Standard> bySlug() {
        Map<String, Standard> known = bundledStandards;
        if (known == null) {
            Map<String, Standard> computed = new LinkedHashMap<>();
            for (var entry : bundled.catalog().practices()) {
                var definition = entry.definition().definition();
                computed.put(entry.slug(), new Standard(digest.of(definition), definition.criteria()));
            }
            known = Map.copyOf(computed);
            bundledStandards = known;
        }
        return known;
    }
}
