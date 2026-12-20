package de.tum.cit.aet.hephaestus.agentruns.sandbox;

import de.tum.cit.aet.hephaestus.agentruns.sandbox.spi.ResourceLimits;
import java.time.Duration;

/** Valid sandbox limits for tests that assert nothing about their values. */
public final class SandboxTestLimits {
    public static final ReviewSandboxDefaults REVIEW = new ReviewSandboxDefaults("agent:test", 2.0);

    public static final ResourceLimits ATTEMPT = REVIEW.forAttempt(Duration.ofMinutes(10));

    private SandboxTestLimits() {}
}
