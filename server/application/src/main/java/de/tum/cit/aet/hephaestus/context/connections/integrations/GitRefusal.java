package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.platform.egress.provider.SourceControlContract;
import org.springframework.modulith.NamedInterface;

/** Why a Git server refused a fetch. Its own answer does not tell: many servers answer 404 for each of these causes. */
@SourceControlContract
@NamedInterface(name = "integrations", propagate = false)
public sealed interface GitRefusal {
    /** The connection has another token now. Git can fetch again with it. */
    @SourceControlContract
    @NamedInterface(name = "integrations", propagate = false)
    record Renewed(GitCredential credential) implements GitRefusal {}

    @SourceControlContract
    @NamedInterface(name = "integrations", propagate = false)
    enum Reason implements GitRefusal {
        /** The provider refuses the credential for its API too. */
        CREDENTIAL,
        /** The provider accepts the credential, but does not show the repository to it. */
        REPOSITORY,
        /** The provider shows the repository to the credential in its API, so only the right to use Git is missing. */
        GIT_PERMISSION,
        /** The provider gave no clear answer: a limit, an outage, or a connection that ended. */
        UNKNOWN
    }
}
