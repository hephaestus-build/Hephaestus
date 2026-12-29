package de.tum.cit.aet.hephaestus.mentor.export;

/** What the Mentor clears for an account in the transaction that ends it, including data its stores also erase. */
public interface MentorAccountErasure {
    void eraseAccount(long accountId);
}
