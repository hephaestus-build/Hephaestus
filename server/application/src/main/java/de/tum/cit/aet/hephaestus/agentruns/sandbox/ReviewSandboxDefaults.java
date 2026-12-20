package de.tum.cit.aet.hephaestus.agentruns.sandbox;

import de.tum.cit.aet.hephaestus.agentruns.sandbox.spi.ResourceLimits;
import java.time.Duration;
import org.springframework.modulith.NamedInterface;

/**
 * What every review sandbox of this server gets, as the operator configured it.
 *
 * @param image the reference of the agent image
 * @param cpus the CPU limit in cores
 */
@NamedInterface(name = "sandbox", propagate = false)
public record ReviewSandboxDefaults(String image, double cpus) {
    /** The limits of one review attempt, which runs until its work deadline. */
    public ResourceLimits forAttempt(Duration maxRuntime) {
        return new ResourceLimits(cpus, maxRuntime);
    }
}
