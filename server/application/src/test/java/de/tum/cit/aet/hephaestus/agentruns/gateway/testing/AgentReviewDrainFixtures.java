package de.tum.cit.aet.hephaestus.agentruns.gateway.testing;

import de.tum.cit.aet.hephaestus.agentruns.gateway.AgentReviewDrain;
import de.tum.cit.aet.hephaestus.agentruns.job.AgentProperties;
import de.tum.cit.aet.hephaestus.agentruns.run.AgentRuns;
import org.springframework.boot.availability.ApplicationAvailability;
import org.springframework.context.ApplicationContext;

/** A gateway of an isolated test context uses its parent's real run rows and readiness. */
public final class AgentReviewDrainFixtures {
    private AgentReviewDrainFixtures() {}

    public static AgentReviewDrain started(ApplicationContext context) {
        var drain = new AgentReviewDrain(
                context.getBean(AgentRuns.class),
                context.getBean(AgentProperties.class),
                context.getBean(ApplicationAvailability.class));
        drain.start();
        return drain;
    }
}
