package de.tum.cit.aet.hephaestus.mentor.spi;

/** What an admission is authorized under, with the generation each authority had at capture. */
public sealed interface AuthorityScope {
    /** The person's own space, with no workspace. */
    record Personal() implements AuthorityScope {}

    /**
     * A workspace the person belongs to. The generation is what the capture read. The recheck does not compare it,
     * because one member's narrowing raises it for everybody ({@link Slack}).
     */
    record Workspace(long workspaceId, long workspaceGeneration) implements AuthorityScope {}

    /**
     * A workspace's Slack binding and the verified native actor on it. It carries no workspace generation: one member's
     * narrowing raises that, and a Slack request must fail only for the person it concerns. The recheck refuses one
     * person through their account generation and current membership, and the whole binding through its generation,
     * which a disconnect, a reinstall or the workspace leaving active advances.
     */
    record Slack(long workspaceId, long bindingId, long bindingGeneration, String nativeActorId)
            implements AuthorityScope {}
}
