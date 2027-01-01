package de.tum.cit.aet.hephaestus.accounts.auth.spi;

/** The claim of the first administrator of an organization. Organizations stores it, and a sign-in redeems it. */
public interface FirstAdministratorClaim {
    /**
     * Removes the claim of this subject at this login server in the current organization.
     *
     * @return the number of claims removed: 0 when the subject has none
     */
    int claim(long server, String subject);
}
