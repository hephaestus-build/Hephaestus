package de.tum.cit.aet.hephaestus.operations.installation.usage;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import de.tum.cit.aet.hephaestus.operations.installation.settings.spi.PublicUsagePolicy;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.reviews.history.contract.Reviews;
import java.net.URI;
import java.time.Duration;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** The totals of the public usage page. Each read asks the switch, and the count is at most 5 minutes old. */
@Service
@ConditionalOnServerRole
class PublicUsageService {
    /** Below this many people, a total can say something about one of them to a reader outside the organization. */
    static final int MINIMUM_PEOPLE = 5;

    private final PublicUsagePolicy policy;
    /** Anyone can call this read, and the count goes through every result. */
    private final LoadingCache<Long, Reviews.Usage> counted;

    PublicUsageService(PublicUsagePolicy policy, Reviews reviews) {
        this.policy = policy;
        this.counted =
                Caffeine.newBuilder().expireAfterWrite(Duration.ofMinutes(5)).build(organization -> reviews.usage());
    }

    PublicUsageDTO read() {
        if (!policy.allowed()) {
            var off = new ResponseStatusException(HttpStatus.NOT_FOUND, "These figures are not available.");
            off.getBody().setInstance(URI.create("/public/usage"));
            throw off;
        }
        var usage = counted.get(OrganizationContext.current().orElseThrow().id());
        return new PublicUsageDTO(
                usage.people() < MINIMUM_PEOPLE
                        ? null
                        : new PublicUsageFiguresDTO(usage.workspaces(), usage.people(), usage.work()));
    }
}
