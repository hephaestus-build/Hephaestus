package de.tum.cit.aet.hephaestus.reviews.runtime;

import de.tum.cit.aet.hephaestus.ai.productfeedback.drafting.ProductFeedbackDrafts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/** Only the authenticated runtime connector calls this. The directory lookup ends before the callback starts. */
@Repository
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class RuntimeOrganizations {
    private final JdbcClient jdbc;
    private final TransactionTemplate transactions;
    private final OrganizationJobs jobs;
    private final ProductFeedbackDrafts drafts;

    OrganizationContext workspace(long workspace) {
        return resolve(() -> jdbc.sql("SELECT public.runtime_workspace_organization(?)")
                .param(workspace)
                .query(Long.class)
                .optional());
    }

    OrganizationContext report(String run) {
        var subject = ProductFeedbackDrafts.Subject.fromKey(run);
        if (!subject.key().equals(run) || subject.generation() <= 0) throw new SecurityException("denied");
        return resolve(() -> drafts.organization(subject.feedbackId()));
    }

    private OrganizationContext resolve(Supplier<Optional<Long>> lookup) {
        Optional<Long> owner = Objects.requireNonNull(transactions.execute(status -> {
            jdbc.sql("SELECT set_config('hephaestus.runtime_callback', 'on', true)")
                    .query(String.class)
                    .single();
            return lookup.get();
        }));
        return owner.flatMap(jobs::active).orElseThrow(() -> new SecurityException("denied"));
    }
}
