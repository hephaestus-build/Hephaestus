package de.tum.cit.aet.hephaestus.context.integrations.git.entities;

/** When the host identifies an erased account, remove its address before applying the answer. */
public interface CommitRemovals {
    boolean erasedAddress(long serverId, String email);

    int removeEmailExcept(long serverId, String email, long commitId);

    int removeEmailFrom(long commitId, long serverId, String email);
}
