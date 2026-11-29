package de.tum.cit.aet.hephaestus.mentor.spi;

import java.util.UUID;

/**
 * Whose authority a source is read under (ADR 0163). The reader checks the source under this scope at each use.
 * {@link #wire()} is the one string form, for provenance and serialization only. Nothing parses it back into
 * authority.
 */
public sealed interface SourceScope {

    /** The provenance string: {@code account:<id>}, {@code workspace:<id>} or {@code team:<workspaceId>:<teamId>}. */
    String wire();

    /** An owner-scoped source, such as an app place, personal guidance or a saved item. */
    record Account(long accountId) implements SourceScope {
        @Override
        public String wire() {
            return "account:" + accountId;
        }
    }

    /** A workspace source, such as a work item, a review result or a Slack channel message. */
    record Workspace(long workspaceId) implements SourceScope {
        @Override
        public String wire() {
            return "workspace:" + workspaceId;
        }
    }

    /**
     * A project team's source in its workspace (ADR 0165), such as a submitted version or an observation of a team
     * review. Only a current member of the team reads it.
     */
    record Team(long workspaceId, UUID teamId) implements SourceScope {
        @Override
        public String wire() {
            return "team:" + workspaceId + ":" + teamId;
        }
    }
}
