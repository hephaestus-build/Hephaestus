package de.tum.cit.aet.hephaestus.reviews.disputes;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckMarkKind;
import de.tum.cit.aet.hephaestus.reviews.disputes.model.CheckMark;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.transaction.annotation.Transactional;

@Transactional(readOnly = true)
public interface CheckMarkRepository extends JpaRepository<CheckMark, UUID> {
    Optional<CheckMark> findByIdAndWorkspaceId(UUID id, long workspaceId);

    Optional<CheckMark> findByIdAndCheckIdAndWorkspaceId(UUID id, UUID checkId, long workspaceId);

    List<CheckMark> findByWorkspaceIdAndCheckIdOrderByCreatedAtDescIdDesc(long workspaceId, UUID checkId);

    List<CheckMark> findByWorkspaceIdAndCheckIdInOrderByCreatedAtDescIdDesc(
            long workspaceId, Collection<UUID> checkIds);

    List<CheckMark> findByWorkspaceIdAndCheckIdIn(long workspaceId, Collection<UUID> checkIds);

    List<CheckMark> findByWorkspaceIdAndCheckIdInAndRemovedAtIsNull(long workspaceId, Collection<UUID> checkIds);

    boolean existsByWorkspaceIdAndCheckIdAndKindAndRemovedAtIsNull(long workspaceId, UUID checkId, CheckMarkKind kind);
}
