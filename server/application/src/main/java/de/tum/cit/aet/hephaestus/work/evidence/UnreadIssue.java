package de.tum.cit.aet.hephaestus.work.evidence;

/** A server-only fact. The connection of another repository is private to workspace staff. */
public record UnreadIssue(String reference, Reason reason) {
    public enum Reason {
        NO_ACCESS,
        NOT_OPENED
    }

    public String note(boolean staff) {
        if (!staff) return "Hephaestus did not read " + reference + ".";
        return switch (reason) {
            case NO_ACCESS -> "Hephaestus has no access to " + reference + " in this workspace.";
            case NOT_OPENED ->
                "Hephaestus does not open issues of other repositories. " + reference
                        + " belongs to a repository of this workspace.";
        };
    }
}
