package de.tum.cit.aet.hephaestus.accounts.core.auth.clientsession;

import org.springframework.modulith.NamedInterface;

/**
 * What an editor-host session may do (ADR 0175). The scopes of a kind are fixed in {@link InstalledClientKind}, are
 * never chosen by the person or the host, and carry no administration. Each host route names the one scope it needs.
 */
@NamedInterface("installed-client-kinds")
public enum HostScope {
    /** Submit the person's work to a team they belong to. */
    SUBMIT("host:submit"),
    /** Read the person's own feedback and their team's. */
    READ_FEEDBACK("host:feedback:read");

    private final String value;

    HostScope(String value) {
        this.value = value;
    }

    /** The scope as the token's {@code scope} claim and the sessions list write it. */
    public String value() {
        return value;
    }

    /** The authority checked by the host security chain. */
    public String authority() {
        return "SCOPE_" + value;
    }
}
