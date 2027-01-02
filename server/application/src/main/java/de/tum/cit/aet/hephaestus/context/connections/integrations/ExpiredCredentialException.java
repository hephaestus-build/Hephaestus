package de.tum.cit.aet.hephaestus.context.connections.integrations;

import org.springframework.modulith.NamedInterface;

/** The stored token is over and its renewal stored no new one. It says nothing about what was asked for. */
@NamedInterface(name = "integrations", propagate = false)
public class ExpiredCredentialException extends SecurityException {
    private static final long serialVersionUID = 1L;

    public ExpiredCredentialException() {
        super("The connection credential expired");
    }
}
