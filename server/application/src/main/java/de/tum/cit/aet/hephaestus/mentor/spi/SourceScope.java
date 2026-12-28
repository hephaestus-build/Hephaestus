package de.tum.cit.aet.hephaestus.mentor.spi;

/**
 * Whose authority a source is read under (ADR 0163). The reader checks the source under this scope at each use.
 * {@link #wire()} is the one string form, for provenance and serialization only. Nothing parses it back into
 * authority.
 */
public sealed interface SourceScope {

    /** The provenance string: {@code account:<id>}, {@code workspace:<id>} or {@code board:<workspaceId>:<boardId>}. */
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

    /** A board's source in its workspace (ADR 0165), such as a version of it or a result of a board review. */
    record Board(long workspaceId, long boardId) implements SourceScope {
        @Override
        public String wire() {
            return "board:" + workspaceId + ":" + boardId;
        }
    }
}
