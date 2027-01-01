package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.ai.usage.productfeedback.drafting.ProductFeedbackDrafts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

/** Only the authenticated runtime connector calls this. The directory lookup ends before the callback starts. */
@Service
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
class RuntimeOrganizations {
    private final RuntimeDirectory directory;
    private final OrganizationJobs jobs;

    <T> T inWorkspace(long workspace, Supplier<T> callback) {
        return resolve(directory.workspace(workspace))
                .bind()
                .call(() -> OrganizationJobs.workspace(workspace).call(callback::get));
    }

    OrganizationContext report(String run) {
        var subject = ProductFeedbackDrafts.Subject.fromKey(run);
        if (!subject.key().equals(run) || subject.generation() <= 0) throw new SecurityException("denied");
        return resolve(directory.report(subject.feedbackId()));
    }

    private OrganizationContext resolve(Optional<Long> owner) {
        return owner.flatMap(jobs::active).orElseThrow(() -> new SecurityException("denied"));
    }
}
