package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

/**
 * The one read of {@link MentorReviewWaiting}: the age of the oldest mentor review work that waits. It is its own type
 * so that no write path of the review intake can reach it, and it reaches no row of an account.
 */
@WorkspaceAgnostic("The oldest waiting review work is one instance-wide age; the definer function names no row")
interface MentorReviewWaitingRepository extends Repository<MentorEvent, UUID> {
    /**
     * The age in seconds of the oldest review work that waits, by stage: {@code event} and {@code attempt}. Two rows,
     * 0 for a stage with no work. Ages only: the definer function names no account, review or request.
     */
    @Query(
            value = "SELECT stage AS \"stage\", seconds AS \"seconds\" FROM public.mentor_review_oldest_waiting()",
            nativeQuery = true)
    List<Waiting> oldestWaiting();

    interface Waiting {
        String getStage();

        double getSeconds();
    }
}
