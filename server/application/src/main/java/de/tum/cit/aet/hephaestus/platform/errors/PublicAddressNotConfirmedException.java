package de.tum.cit.aet.hephaestus.platform.errors;

import java.io.Serial;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/**
 * Something must change at a provider, and this installation may not change anything there until an instance admin
 * confirms its public address ({@code connections.egress.ProviderChangesQuery}). Nothing was sent.
 */
public final class PublicAddressNotConfirmedException extends ErrorResponseException {
    @Serial
    private static final long serialVersionUID = 1L;

    private static final String DETAIL =
            "An instance admin must confirm this server's address before Hephaestus changes webhooks or tokens."
                    + " Nothing was changed.";

    public PublicAddressNotConfirmedException() {
        super(
                HttpStatus.CONFLICT,
                ProblemType.PUBLIC_ADDRESS_NOT_CONFIRMED.problem(
                        HttpStatus.CONFLICT, "This server's address is not confirmed", DETAIL),
                null);
    }
}
