package de.tum.cit.aet.hephaestus.platform.runtime;

import de.tum.cit.aet.hephaestus.Application;
import org.springframework.test.context.ContextConfiguration;

/** The agent runtime with the application context of a server. */
@ContextConfiguration(classes = Application.class)
public final class AgentRuntimeWithoutCluster {
    private AgentRuntimeWithoutCluster() {}
}
