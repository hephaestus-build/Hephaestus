package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import java.io.Serial;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Resume found copies outside Hephaestus that the request did not list (#5258). An earlier confirmation does not cover
 * them. The Resume transaction still commits the rebuilt selection, so the request lists them for the next confirmation.
 */
final class ExternalCopiesFoundOnResume extends ResponseStatusException {
    @Serial
    private static final long serialVersionUID = 1L;

    ExternalCopiesFoundOnResume(List<PersonDataContributor.ExternalDelivery> found) {
        super(
                HttpStatus.CONFLICT,
                "Resume found feedback outside Hephaestus that this request did not list: "
                        + found.stream()
                                .map(PersonDataContributor.ExternalDelivery::locator)
                                .collect(Collectors.joining(", "))
                        + ". Use the un-deliver runbook to remove it. Then resume again and confirm the removal.");
    }
}
