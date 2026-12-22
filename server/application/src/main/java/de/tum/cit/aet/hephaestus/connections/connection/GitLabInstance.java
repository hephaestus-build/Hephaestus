package de.tum.cit.aet.hephaestus.connections.connection;

import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** The one GitLab server that a workspace can connect to: the default one of the operator. */
@NamedInterface(name = "api", propagate = false)
public interface GitLabInstance {
    /**
     * The address as the operator configured it, when {@code serverUrl} is blank or names it. Refuses another server
     * before a token is sent there.
     */
    String require(@Nullable String serverUrl);
}
