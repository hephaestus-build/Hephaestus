package de.tum.cit.aet.hephaestus.accounts.core.auth.spi;

import java.io.Serial;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/**
 * A caller that acts for one person only cannot go on, because {@link PeopleRegistry#ensureHuman} refused that person.
 * The web edge answers 409 with the refusal's message.
 */
public final class HumanAccountRefusedException extends ErrorResponseException {
    @Serial
    private static final long serialVersionUID = 1L;

    private final HumanAccount.Refusal refusal;

    public HumanAccountRefusedException(HumanAccount.Refusal refusal) {
        super(HttpStatus.CONFLICT);
        setTitle("Identity unavailable");
        setDetail(refusal.message());
        this.refusal = refusal;
    }

    public HumanAccount.Refusal refusal() {
        return refusal;
    }
}
