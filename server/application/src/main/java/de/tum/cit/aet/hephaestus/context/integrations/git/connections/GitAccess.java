package de.tum.cit.aet.hephaestus.context.integrations.git.connections;

import de.tum.cit.aet.hephaestus.context.connections.contract.SourceControlContract;

/** Whether a workspace can sign Git in at the server of a repository. */
@SourceControlContract
public sealed interface GitAccess {
    @SourceControlContract
    record Granted(GitCredential credential) implements GitAccess {}

    /**
     * The workspace has no active connection to this server, or its connection has no token to give, for example because
     * the provider refuses our app.
     */
    @SourceControlContract
    record None() implements GitAccess {}

    /**
     * The provider gave no token now: it did not answer, or it limited us. This says nothing about the access of the
     * workspace, so the same work can be tried again. The cause tells how the provider failed.
     */
    @SourceControlContract
    record Unavailable(Throwable cause) implements GitAccess {}
}
