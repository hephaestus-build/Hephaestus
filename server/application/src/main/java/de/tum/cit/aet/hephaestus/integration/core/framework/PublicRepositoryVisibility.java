package de.tum.cit.aet.hephaestus.integration.core.framework;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

/**
 * When a repository counts as public on its provider: the one home of the rule (ADR 0093 decision 13, ADR 0125 decision
 * 7). Its stored visibility is public, and a sync confirmed that within the maximum age, so a repository that turned
 * private on the provider stops counting once its confirmation ages out, and at once when a sync records it. The public
 * activity pages and the scan export read these conditions; native SQL names the repository {@code r} and its monitor
 * {@code m}, and binds {@code :visibilityMaxAgeSeconds} to {@link #maxAgeSeconds()}.
 */
@Component
public class PublicRepositoryVisibility {
    /** The stored visibility of repository {@code r}. An internal repository is seen by some people only. */
    public static final String REPOSITORY = """
        r.visibility = 'PUBLIC' AND NOT r.is_private
            AND EXISTS (SELECT 1 FROM identity_provider p WHERE p.id = r.provider_id AND p.type IN ('GITHUB', 'GITLAB'))
        """;

    /** Monitor {@code m} is available, and its last sync confirmed the repository public within the maximum age. */
    public static final String MONITOR = """
        m.unavailable_since IS NULL
          AND m.repository_visibility_confirmed_at = m.public_observation_at
          AND m.repository_visibility_confirmed_at > statement_timestamp() - make_interval(secs => :visibilityMaxAgeSeconds)
          AND m.repository_visibility_confirmed_at <= statement_timestamp()
        """;

    private final double maxAgeSeconds;

    PublicRepositoryVisibility(
            @Value("${hephaestus.public-activity.repository-visibility-max-age:48h}") Duration maxAge) {
        Assert.isTrue(
                !maxAge.isNegative() && !maxAge.isZero(), "Public repository visibility max age must be positive");
        this.maxAgeSeconds = maxAge.getSeconds() + maxAge.getNano() / 1_000_000_000.0;
    }

    public double maxAgeSeconds() {
        return maxAgeSeconds;
    }
}
