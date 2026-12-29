package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.reviews.handler.ResultAdmissionService;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAttemptGuard;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
public class ReviewAttemptGuardService implements ReviewAttemptGuard {
    private final ReviewJobRepository jobs;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireOwner(long workspaceId, UUID jobId, int attempt) {
        if (jobs.lockRunningAttempt(jobId, workspaceId, null, attempt).isEmpty())
            throw new ResultAdmissionService.StaleAttemptException();
    }
}
