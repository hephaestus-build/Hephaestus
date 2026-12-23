package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import org.springframework.modulith.NamedInterface;

/**
 * A tool that a workspace can connect in this version. Its folder registers it as a bean on every server, also where the
 * instance turns it off, because a stored connection then waits until the tool is on again.
 *
 * @param turnedOn whether this instance runs the tool
 */
@NamedInterface(name = "provider", propagate = false)
public record ConnectableTool(IntegrationKind kind, boolean turnedOn) {}
