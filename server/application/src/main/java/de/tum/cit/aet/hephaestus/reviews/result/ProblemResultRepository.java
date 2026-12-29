package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.Result;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The problems of a workspace by id, with the ids of their results. */
interface ProblemResultRepository extends Repository<Result, UUID> {

    @NativeQuery("SELECT p.id AS problemId, p.result_id AS resultId FROM problem p"
            + " WHERE p.workspace_id = :workspaceId AND p.id IN (:problemIds)")
    List<Row> findIn(@Param("workspaceId") long workspaceId, @Param("problemIds") Collection<UUID> problemIds);

    record Row(UUID problemId, UUID resultId) {}
}
