package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.List;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gives the plan entries of an account that nobody could sign in to, to the person who claimed it. A plan names the two
 * by a text, so each text that has the name changes with it.
 */
@Transactional(readOnly = true)
public interface ClaimedPersonRepository extends Repository<FeedbackDelivery, FeedbackDelivery.Id> {
    /** A session that holds notes about somebody. */
    record Appearance(long workspaceId, String session) {}

    /**
     * Moves the rows, and returns the sessions that hold notes about the account.
     *
     * @param claimed the account of the person. It is {@code unclaimed} itself when they take over that account.
     */
    @WorkspaceAgnostic("A claim moves the rows of one account in every workspace")
    @NativeQuery("""
            SELECT workspace_id, session FROM public.claim_person_plan_rows(:unclaimed, :claimed)
            ORDER BY workspace_id, session
            """)
    List<Appearance> claim(@Param("unclaimed") long unclaimed, @Param("claimed") long claimed);
}
