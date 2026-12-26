package de.tum.cit.aet.hephaestus.practices.contract;

import java.util.Optional;

/** Keeps a practice while another module writes a row that names it. */
public interface PracticeLocks {
    /**
     * The practice in use, held so that its delete waits for the caller's transaction or came before it. Empty for a
     * draft, for an unknown ID and for a practice of another workspace. It needs the caller's transaction.
     */
    Optional<HeldPractice> holdInUse(long workspaceId, long practiceId);

    /** @param kind the kind of item that the practice reviews */
    record HeldPractice(String slug, String kind) {}
}
