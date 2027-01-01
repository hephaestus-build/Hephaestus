package de.tum.cit.aet.hephaestus.connections.integrations;

/** The stored token is over and its renewal stored no new one. It says nothing about what was asked for. */
public class ExpiredCredentialException extends SecurityException {
    public ExpiredCredentialException() {
        super("The connection credential expired");
    }
}
