package de.tum.cit.aet.hephaestus.operations.productfeedback;

import java.util.ArrayList;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Reads the destination singleton; before an operator saves one, nothing is configured. */
@Component
@RequiredArgsConstructor
public class DestinationSettings {
    private final ProductFeedbackDestinationRepository repository;

    /** @param nativeId GitHub's ID, or null while it is not known */
    public record PrivateRepository(
            String nameWithOwner, @Nullable Long nativeId) {}

    /** The instance's private destination, which cannot be a workspace source. */
    public Optional<PrivateRepository> privateRepository() {
        ProductFeedbackDestination destination = current();
        return Optional.ofNullable(destination.getPrivateRepository())
                .map(name -> new PrivateRepository(name, destination.getPrivateRepositoryNativeId()));
    }

    ProductFeedbackDestination current() {
        return repository.findById(ProductFeedbackDestination.SINGLETON).orElseGet(ProductFeedbackDestination::new);
    }

    /** Serializes draft quota admission with operator changes to the singleton. */
    ProductFeedbackDestination locked() {
        return repository
                .findForUpdate(ProductFeedbackDestination.SINGLETON)
                .orElseGet(ProductFeedbackDestination::new);
    }

    /** Puts a newly filed public issue at the head of the snapshot that drafting reads, in the caller's transaction. */
    void recordPublicIssue(long number, String title) {
        repository.findById(ProductFeedbackDestination.SINGLETON).ifPresent(destination -> {
            var entries = new ArrayList<>(Snapshot.read(destination.getSnapshot()));
            entries.addFirst(new Snapshot.Entry(number, title));
            destination.setSnapshot(Snapshot.write(entries));
        });
    }
}
