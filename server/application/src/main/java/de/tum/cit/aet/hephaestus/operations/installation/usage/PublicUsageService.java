package de.tum.cit.aet.hephaestus.operations.installation.usage;

import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import de.tum.cit.aet.hephaestus.operations.installation.settings.PublicUsagePolicyService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.reviews.history.contract.Reviews;
import java.net.URI;
import java.time.Duration;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** The totals of the Statistics page. Each read asks the switch, and the count is at most 5 minutes old. */
@Service
@ConditionalOnServerRole
class PublicUsageService {
    /** Below this many people, a total can say something about one of them to a reader outside the installation. */
    static final int MINIMUM_PEOPLE = 5;

    private final PublicUsagePolicyService policy;
    private final OrganizationJobs organizations;
    private final Reviews reviews;

    /** Anyone can call the read, and the count goes through every check, so the installation has one count for all. */
    private final LoadingCache<String, Optional<PublicUsageFiguresDTO>> counted =
            Caffeine.newBuilder().expireAfterWrite(Duration.ofMinutes(5)).build(installation -> count());

    PublicUsageService(PublicUsagePolicyService policy, OrganizationJobs organizations, Reviews reviews) {
        this.policy = policy;
        this.organizations = organizations;
        this.reviews = reviews;
    }

    PublicUsageDTO read() {
        if (!policy.allowed()) {
            var off = new ResponseStatusException(HttpStatus.NOT_FOUND, "These figures are not available.");
            off.getBody().setInstance(URI.create("/public/usage"));
            throw off;
        }
        return new PublicUsageDTO(counted.get("installation").orElse(null));
    }

    /**
     * Sums the counts that each organization makes of its own rows. The floor holds for the sum. What one organization
     * counted never leaves this method.
     */
    private Optional<PublicUsageFiguresDTO> count() {
        long workspaces = 0;
        long people = 0;
        long work = 0;
        for (var usage : organizations.inEveryOrganization(reviews::usage)) {
            workspaces += usage.workspaces();
            people += usage.people();
            work += usage.work();
        }
        return people < MINIMUM_PEOPLE
                ? Optional.empty()
                : Optional.of(new PublicUsageFiguresDTO(workspaces, people, work));
    }
}
