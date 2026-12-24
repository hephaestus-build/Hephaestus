package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewMemberAiPolicy;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewWriters;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The item that an attempt reads: its one source, and its pin, which the people of the work can refuse. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class AttemptItems {
    private final List<ItemSource> sources;
    private final ReviewWriters writers;
    private final ReviewMemberAiPolicy memberAi;

    ItemSource source(ItemRef item) {
        var matching = sources.stream().filter(source -> source.supports(item)).toList();
        if (matching.size() != 1) throw new IllegalStateException("The item needs exactly one capture source");
        return matching.getFirst();
    }

    /**
     * Pins the item for the attempt, before any model reads it. An event review reads what its occasion retained, never
     * the work as it changed since. Empty when a person has not allowed the read, or when the AI choice of a writer
     * refuses the model of the attempt: the choice can be newer than the plan.
     */
    Optional<ItemSnapshot> pin(
            ReviewJob job, ItemSource source, ItemRef item, ItemVersion version, @Nullable UUID occasion) {
        try {
            var snapshot = occasion == null ? source.pin(item, version) : source.pinOccasion(item, version, occasion);
            return writers.refusing(source, snapshot, account -> memberAi.choiceExcludesModel(job, account))
                            .isEmpty()
                    ? Optional.of(snapshot)
                    : Optional.empty();
        } catch (RuntimeException failure) {
            if (ItemCaptureException.consentRefusalIn(failure) == null) throw failure;
            return Optional.empty();
        }
    }
}
