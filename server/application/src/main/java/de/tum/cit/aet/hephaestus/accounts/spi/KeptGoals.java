package de.tum.cit.aet.hephaestus.accounts.spi;

import java.util.Collection;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The account goal as the mentor may use it: whether the account still keeps a goal that an answer read, which goal a new
 * check-in follows up, and the goal that the person's own question reads. The account module implements it.
 */
public interface KeptGoals {

    /**
     * The goal ids among {@code goalIds} that the account still keeps with its words. An edit keeps a goal's id, so an
     * edited goal stays kept. Forget removes the words, and a later save mints a new id, so a forgotten goal is never kept
     * again. It runs in the caller's transaction, which binds the account as its owner.
     */
    Set<String> kept(long accountId, Collection<String> goalIds);

    /**
     * The id of the goal that the account keeps now, or none. It takes the goal's owner lock first, so a Save or a
     * Forget waits until the caller's transaction ends, and a Forget then deletes what the caller linked to the goal.
     * It runs in the caller's transaction, which binds the account as its owner.
     */
    @Nullable
    UUID lockCurrentGoal(long accountId);

    /**
     * The goal with its words, for the owner's own question outside a workspace; empty when the account keeps none. Only
     * the mentor's commitments reader calls it, and only for an attempt that the owner's confirmed personal use admitted.
     * It runs in the caller's transaction, which binds the account as its owner.
     */
    Optional<Goal> current(long accountId);

    /** @param revision changes with each edit, so an answer records which words it read */
    record Goal(UUID id, long revision, String words) {
        @Override
        public String toString() {
            return "Goal[id=" + id + "]";
        }
    }
}
