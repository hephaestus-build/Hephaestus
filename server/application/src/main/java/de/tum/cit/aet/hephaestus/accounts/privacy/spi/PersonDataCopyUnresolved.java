package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.io.Serial;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * A copy outside Hephaestus whose provider write started and that nothing settled, so nothing says where its words are.
 * An erasure that meets it is admitted and stops with its hold until an administrator settles the copy. The request page
 * lists the copy by {@link #copies()}, and the reason names the copy and the check that settles it.
 */
public final class PersonDataCopyUnresolved extends ResponseStatusException {
    @Serial
    private static final long serialVersionUID = 1L;

    /** The store's copies outside Hephaestus. The locator of an unresolved copy names the copy and its check. */
    private final transient List<PersonDataContributor.ExternalDelivery> copies;

    public PersonDataCopyUnresolved(String reason, List<PersonDataContributor.ExternalDelivery> copies) {
        super(HttpStatus.CONFLICT, reason);
        this.copies = List.copyOf(copies);
    }

    public List<PersonDataContributor.ExternalDelivery> copies() {
        return copies;
    }
}
