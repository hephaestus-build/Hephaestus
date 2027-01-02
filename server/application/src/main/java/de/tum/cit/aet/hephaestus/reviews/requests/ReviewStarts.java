package de.tum.cit.aet.hephaestus.reviews.requests;

import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** A server still records changes, invalidates results and expires occasions without an agent runtime. */
@Component
public class ReviewStarts {
    private final boolean enabled;

    @Autowired
    public ReviewStarts(Environment environment) {
        this(RuntimeRole.hasAgentRuntime(environment));
    }

    public ReviewStarts(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean enabled() {
        return enabled;
    }
}
