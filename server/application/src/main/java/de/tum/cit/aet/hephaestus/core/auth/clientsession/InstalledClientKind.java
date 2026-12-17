package de.tum.cit.aet.hephaestus.core.auth.clientsession;

import java.time.Duration;
import java.util.List;
import org.springframework.modulith.NamedInterface;

/**
 * What kind of installed client a session belongs to. The kind fixes which door the client refreshes at, how long a
 * rotated-away refresh secret still answers "rotated" instead of ending the session, and, for an editor host, its
 * lifetimes and scopes.
 */
@NamedInterface("installed-client-kinds")
public enum InstalledClientKind {
    /** A Chrome extension, identified by its extension id. */
    BROWSER_EXTENSION(Door.FIRST_PARTY, Duration.ZERO, Duration.ZERO, Duration.ZERO),
    /** A third-party MCP client, identified by the URL of its client ID metadata document (ADR 0110). */
    MCP_CLIENT(Door.MCP, Duration.ZERO, Duration.ZERO, Duration.ZERO),
    /** The Figma plugin, in FigJam and in Figma Design (ADR 0175). */
    FIGMA_PLUGIN(Door.EDITOR_HOST, Duration.ofSeconds(60), Duration.ofDays(30), Duration.ofDays(90));

    /** Where a session of the kind refreshes. A secret presented at another door is refused without a change. */
    public enum Door {
        FIRST_PARTY,
        MCP,
        EDITOR_HOST
    }

    private final Door door;
    private final Duration refreshGrace;
    private final Duration idleLapse;
    private final Duration absoluteLifetime;

    InstalledClientKind(Door door, Duration refreshGrace, Duration idleLapse, Duration absoluteLifetime) {
        this.door = door;
        this.refreshGrace = refreshGrace;
        this.idleLapse = idleLapse;
        this.absoluteLifetime = absoluteLifetime;
    }

    public Door door() {
        return door;
    }

    public boolean isEditorHost() {
        return door == Door.EDITOR_HOST;
    }

    /**
     * How long after a rotation the previous refresh secret answers "rotated" and ends nothing: two windows of one host
     * refreshed at once. Zero ends the session at once, as for every kind but an editor host.
     */
    public Duration refreshGrace() {
        return refreshGrace;
    }

    /** An editor host's session ends this long after its last refresh. */
    public Duration idleLapse() {
        return idleLapse;
    }

    /** An editor host's session ends this long after its sign-in, whatever its use. */
    public Duration absoluteLifetime() {
        return absoluteLifetime;
    }

    /** What a session of the kind may do; empty for a kind whose token carries the account's roles. */
    public List<HostScope> scopes() {
        return switch (this) {
            case FIGMA_PLUGIN -> List.of(HostScope.SUBMIT, HostScope.READ_FEEDBACK, HostScope.MENTOR_CONVERSATION);
            case BROWSER_EXTENSION, MCP_CLIENT -> List.of();
        };
    }
}
