package de.tum.cit.aet.hephaestus.workspaces.contract;

public record WorkspaceFacts(long id, String slug, String displayName, boolean personal, State state) {
    public enum State {
        ACTIVE,
        SUSPENDED,
        PURGED
    }

    public boolean active() {
        return state == State.ACTIVE;
    }
}
