package de.tum.cit.aet.hephaestus.mentoring.conversations.spi;

/** What an admission is authorized under, with the generation each authority had at capture. */
public sealed interface AuthorityScope {
    /** The person's own space, with no workspace. */
    record Personal() implements AuthorityScope {}

    /**
     * A workspace the person belongs to. The generation is what the capture read. The recheck does not compare it,
     * because one member's narrowing raises it for everybody.
     */
    record Workspace(long workspaceId, long workspaceGeneration) implements AuthorityScope {}
}
