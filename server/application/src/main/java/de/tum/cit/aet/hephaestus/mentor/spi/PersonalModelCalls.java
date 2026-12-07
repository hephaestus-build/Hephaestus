package de.tum.cit.aet.hephaestus.mentor.spi;

/**
 * Sends one model call of a leased personal attempt through the model proxy, in this process. The agent module
 * implements it. Before any byte leaves, the proxy checks that the credential still holds its lease and that the grant
 * still allows the call, waits for capacity in the model's call pool, and asks the dispatch grant to hold the call's
 * bound against the personal purse ({@link PersonalModelAdmission#grant}). A refusal sends nothing and spends nothing.
 * A granted call is sent once: this port never sends it again, and the runner decides whether to ask again.
 */
public interface PersonalModelCalls {
    /**
     * @param body the request in the frozen model's protocol; it must not ask for a stream
     */
    PersonalCallOutcome send(PersonalAttemptCredential credential, byte[] body);
}
