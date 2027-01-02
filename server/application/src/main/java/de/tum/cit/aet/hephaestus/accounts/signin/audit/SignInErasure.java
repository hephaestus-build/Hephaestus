package de.tum.cit.aet.hephaestus.accounts.signin.audit;

import java.util.List;

/** Removes the account and its request metadata from the sign-in history. */
public interface SignInErasure {
    List<Long> findActors(Long[] accountIds);

    int redactAuthEvents(Long accountId);
}
