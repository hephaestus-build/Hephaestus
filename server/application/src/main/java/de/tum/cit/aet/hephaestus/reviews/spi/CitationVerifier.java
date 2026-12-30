package de.tum.cit.aet.hephaestus.reviews.spi;

import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/** Kind-specific citation and claim-basis checks. Core performs the generic checks itself.
 * This port keeps provider implementations outside the review pipeline, which cannot import adapter types. */
public interface CitationVerifier {
    Set<ItemKind> kinds();

    /** Load any stored facts before taking the copy lease. The returned check uses no database connection. */
    default Function<CitationCheck, CitationVerdict> prepare(ItemRef item, ItemVersion version) {
        return _ -> new CitationVerdict(List.of(), Map.of());
    }

    /** The captured change whose complete list of files can establish applicability. */
    default @Nullable SourceKind changeSource(ItemKind item) {
        return null;
    }

    default @Nullable String writer(EvidenceCitation citation, int offset, Function<String, @Nullable String> record) {
        return null;
    }

    /** The captured label of the writer at this occurrence, where the source names one. */
    default @Nullable String writerLabel(
            EvidenceCitation citation, int offset, Function<String, @Nullable String> record) {
        return null;
    }

    /** Whether any verified citation intersects a line that the pinned change adds or removes. */
    default boolean hasChangedLine(CitationCheck check) {
        return false;
    }
}
