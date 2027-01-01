package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.platform.egress.provider.SourceControlContract;
import org.springframework.modulith.NamedInterface;

/** Whether a workspace can sign Git in at the server of a repository. */
@SourceControlContract
@NamedInterface(name = "integrations", propagate = false)
public sealed interface GitAccess {
    @SourceControlContract
    @NamedInterface(name = "integrations", propagate = false)
    record Granted(GitCredential credential) implements GitAccess {}

    /**
     * The workspace has no active connection to this server, or its connection has no token to give, for example because
     * the provider refuses our app.
     */
    @SourceControlContract
    @NamedInterface(name = "integrations", propagate = false)
    record None() implements GitAccess {}

    /**
     * The provider gave no token now: it did not answer, or it limited us. This says nothing about the access of the
     * workspace, so the same work can be tried again. The cause tells how the provider failed.
     */
    @SourceControlContract
    @NamedInterface(name = "integrations", propagate = false)
    record Unavailable(Throwable cause) implements GitAccess {}
}
