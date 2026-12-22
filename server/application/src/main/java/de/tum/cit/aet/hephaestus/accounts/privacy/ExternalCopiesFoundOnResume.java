package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import java.io.Serial;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Resume found copies outside Hephaestus that no confirmation of the request covers (#5258): the request did not list
 * them then. The Resume transaction still commits the rebuilt selection, so the request lists them for the next
 * confirmation.
 */
final class ExternalCopiesFoundOnResume extends ResponseStatusException {
    @Serial
    private static final long serialVersionUID = 1L;

    ExternalCopiesFoundOnResume(List<PersonDataContributor.ExternalDelivery> found) {
        super(
                HttpStatus.CONFLICT,
                "Resume found feedback outside Hephaestus that no confirmation covers yet: "
                        + found.stream()
                                .map(PersonDataContributor.ExternalDelivery::locator)
                                .collect(Collectors.joining(", "))
                        + ". Use the un-deliver runbook to remove it. Then resume again and confirm the removal.");
    }
}
