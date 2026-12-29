package de.tum.cit.aet.hephaestus.platform.runtime;

import de.tum.cit.aet.hephaestus.Application;
import org.springframework.test.context.ContextConfiguration;

/**
 * The agent runtime's application graph without a cluster: no Kubernetes client. A
 * context built from it resolves every agent runtime bean and starts no sandbox.
 */
@ContextConfiguration(classes = Application.class)
@WithoutKubernetes
public final class AgentRuntimeWithoutCluster {
    private AgentRuntimeWithoutCluster() {}
}
