package de.tum.cit.aet.hephaestus.platform.audit.auth;

/** The caller chooses whether the audit entry commits with the operation or separately. */
public interface AuthEventWriter {
    boolean write(AuthEventData data);

    boolean writeInCurrentTransaction(AuthEventData data);

    boolean writeNowInCurrentTransaction(AuthEventData data);
}
