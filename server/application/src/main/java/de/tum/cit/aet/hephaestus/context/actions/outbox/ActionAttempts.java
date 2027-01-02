package de.tum.cit.aet.hephaestus.context.actions.outbox;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.Comparator;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** How the attempts of a kind go on this instance, in every organization. It names no action and no content. */
@Service
@RequiredArgsConstructor
public class ActionAttempts {
    private final ActionStore store;
    private final OrganizationJobs organizations;

    /**
     * The newest attempt of a kind; empty while no attempt is on record. It reads each organization in its own
     * transaction, so a caller must hold none.
     */
    @Transactional(propagation = Propagation.NEVER)
    public Optional<LastAttempt> last(ActionKind kind) {
        var each = organizations.inEveryOrganization(() -> store.lastAttempt(kind)).stream()
                .flatMap(Optional::stream)
                .toList();
        long waiting = each.stream().mapToLong(LastAttempt::waitingForRetry).sum();
        return each.stream()
                .max(Comparator.comparing(LastAttempt::at))
                .map(newest -> new LastAttempt(newest.state(), newest.at(), waiting));
    }
}
