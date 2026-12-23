package de.tum.cit.aet.hephaestus.accounts.spi;

import java.util.Collection;
import java.util.Set;

/** Whether the account still keeps a goal that an answer of the mentor read. The account module implements it. */
public interface KeptGoals {

    /**
     * The goal ids among {@code goalIds} that the account still keeps with its words. An edit keeps a goal's id, so an
     * edited goal stays kept. Forget removes the words, and a later save mints a new id, so a forgotten goal is never kept
     * again. It runs in the caller's transaction, which binds the account as its owner.
     */
    Set<String> kept(long accountId, Collection<String> goalIds);
}
