package de.tum.cit.aet.hephaestus.work.spi;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

/**
 * How recently a sync, or on GitLab a system hook, must have confirmed a repository public on its provider for it to count as public: the one home of
 * that freshness rule (ADR 0093 decision 13, ADR 0125 decision 7). The public activity pages and the scan export read it.
 * A proof of a private repository's readers has the same bound.
 * A repository that turned private stops counting at once when a sync or a provider event records it, and otherwise once
 * its confirmation ages out. A confirmation also stops counting when the access that it was made with changes, which
 * the view {@code repository_proof} decides. Native SQL names the monitor {@code m} and binds {@code :visibilityMaxAgeSeconds} to
 * {@link #maxAgeSeconds()}.
 */
@Component
public class PublicRepositoryVisibility {
    /** Monitor {@code m} is available, and its last sync or GitLab system hook confirmed the repository public within the maximum age. */
    public static final String MONITOR = """
        m.unavailable_since IS NULL
          AND m.repository_visibility_confirmed_at = m.public_observation_at
          AND m.repository_visibility_confirmed_at > statement_timestamp() - make_interval(secs => :visibilityMaxAgeSeconds)
          AND m.repository_visibility_confirmed_at <= statement_timestamp()
          AND EXISTS (SELECT 1 FROM repository_proof proof WHERE proof.monitor_id = m.id AND proof.is_current)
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
