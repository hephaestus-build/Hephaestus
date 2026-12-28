package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.agentruns.run.model.PracticeModelPurpose;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The model purposes that one practice names, compared with those that this server knows.
 *
 * @param known the named purposes that this server knows, none for a practice that names none
 * @param reason why the practice is withheld, or null when this server knows every purpose that it names
 */
record PracticeModels(
        Set<PracticeModelPurpose> known, @Nullable String reason) {
    PracticeModels {
        known = Set.copyOf(known);
    }

    static PracticeModels of(List<String> names) {
        var known = EnumSet.noneOf(PracticeModelPurpose.class);
        String reason = null;
        for (var name : names) {
            var purpose = PracticeModelPurpose.named(name);
            if (purpose.isPresent()) known.add(purpose.orElseThrow());
            else reason = ReviewWithholdings.MODEL_PURPOSE_UNKNOWN;
        }
        return new PracticeModels(known, reason);
    }

    /** The models of {@code bound} that serve a purpose of the practice. */
    List<BoundModelSlot> from(List<BoundModelSlot> bound) {
        return bound.stream()
                .filter(model ->
                        known.stream().anyMatch(purpose -> purpose.slot().equals(model.slot())))
                .toList();
    }
}
