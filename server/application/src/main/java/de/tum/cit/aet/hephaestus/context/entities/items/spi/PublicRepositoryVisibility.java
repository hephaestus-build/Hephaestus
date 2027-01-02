package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.Assert;

/**
 * How recently a sync, or on GitLab a system hook, must have confirmed a repository public on its provider for it to count as public: the one home of
 * that freshness rule (ADR 0093 decision 13).
 * A proof of a private repository's readers has the same bound.
 * A repository that turned private stops counting at once when a sync or a provider event records it, and otherwise once
 * its confirmation ages out. A confirmation also stops counting when the access that it was made with changes, which
 * the views {@code github.repository_proof} and {@code gitlab.project_proof} decide. The SQL of each tool binds
 * {@code :visibilityMaxAgeSeconds} to {@link #maxAgeSeconds()}.
 */
@Component
public class PublicRepositoryVisibility {
    private final double maxAgeSeconds;

    PublicRepositoryVisibility(@Value("${hephaestus.sync.repository-confirmation-max-age:48h}") Duration maxAge) {
        Assert.isTrue(
                !maxAge.isNegative() && !maxAge.isZero(), "Public repository visibility max age must be positive");
        this.maxAgeSeconds = maxAge.getSeconds() + maxAge.getNano() / 1_000_000_000.0;
    }

    public double maxAgeSeconds() {
        return maxAgeSeconds * 1000;
    }
}
