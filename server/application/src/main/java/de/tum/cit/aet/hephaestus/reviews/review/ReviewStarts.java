package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeRole;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** A server still records changes, invalidates results and expires occasions when the agent is off. */
@Component
public class ReviewStarts {
    private final boolean enabled;

    @Autowired
    public ReviewStarts(Environment environment) {
        this(environment.getProperty(RuntimeRole.AGENT_ENABLED_PROPERTY, Boolean.class, false)
                || environment.containsProperty("hephaestus.runtime.url"));
    }

    public ReviewStarts(boolean enabled) {
        this.enabled = enabled;
    }

    public boolean enabled() {
        return enabled;
    }
}
