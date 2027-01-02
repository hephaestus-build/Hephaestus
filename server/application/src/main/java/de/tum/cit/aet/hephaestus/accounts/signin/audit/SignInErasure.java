package de.tum.cit.aet.hephaestus.accounts.signin.audit;

/** Removes the account and its request metadata from the sign-in history. */
public interface SignInErasure {
    int redactAuthEvents(Long accountId);
}
