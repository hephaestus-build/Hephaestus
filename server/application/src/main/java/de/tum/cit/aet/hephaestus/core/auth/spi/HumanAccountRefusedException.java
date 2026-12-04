package de.tum.cit.aet.hephaestus.core.auth.spi;

import java.io.Serial;

/**
 * A caller that acts for one person only cannot go on, because {@link PeopleRegistry#ensureHuman} refused that person.
 * The web edge answers 409 with the refusal's message.
 */
public class HumanAccountRefusedException extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;

    private final HumanAccount.Refusal refusal;

    public HumanAccountRefusedException(HumanAccount.Refusal refusal) {
        super(refusal.message());
        this.refusal = refusal;
    }

    public HumanAccount.Refusal refusal() {
        return refusal;
    }
}
