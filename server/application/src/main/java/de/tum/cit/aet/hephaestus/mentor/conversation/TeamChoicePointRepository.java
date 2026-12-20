package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamChoicePoints;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The choice points of a team's discussions. */
interface TeamChoicePointRepository extends Repository<TeamMessage, UUID> {

    @NativeQuery("""
            SELECT DISTINCT m.choice_practice_id AS practiceId, m.choice_problem_identity AS problemIdentity
            FROM team_message m
            JOIN team_thread t ON t.id = m.thread_id AND t.workspace_id = m.workspace_id
            WHERE m.workspace_id = :workspaceId AND m.team_id = :teamId AND t.team_id = :teamId
                AND t.review_id IN (:reviewIds)
                AND m.choice_practice_id IS NOT NULL AND m.choice_problem_identity IS NOT NULL
            """)
    List<TeamChoicePoints.Point> findEarlier(
            @Param("workspaceId") long workspaceId,
            @Param("teamId") UUID teamId,
            @Param("reviewIds") Collection<UUID> reviewIds);
}
