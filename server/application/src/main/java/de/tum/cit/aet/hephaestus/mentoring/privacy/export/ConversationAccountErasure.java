package de.tum.cit.aet.hephaestus.mentoring.privacy.export;

/** What Hephaestus clears for an account in the transaction that ends it, including data its stores also erase. */
public interface ConversationAccountErasure {
    void eraseAccount(long accountId);
}
