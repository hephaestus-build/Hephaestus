package de.tum.cit.aet.hephaestus.work.api;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.WorkAdmission.Admitted;
import de.tum.cit.aet.hephaestus.work.api.WorkDirectoryRepository.Candidate;
import de.tum.cit.aet.hephaestus.work.contract.OpenableItems;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemReferenceSource.Batch;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * It takes an account and no {@code PersonAct}, because a Mentor tool acts for the person of its turn without a
 * sign-in. So it binds no owner, and captured work, which only its sender opens, stays closed here.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
class OpenableWork implements OpenableItems {
    private final StandingWorkspaceAccess members;
    private final WorkDirectoryRepository rows;
    private final WorkAdmission admission;

    @Override
    public Opening open(long workspaceId, long accountId, Collection<Long> itemIds) {
        var ids = itemIds.stream().distinct().sorted().toList();
        if (ids.isEmpty() || !members.isMember(workspaceId, accountId)) return Opening.NONE;
        var admitted = new ArrayList<Admitted>();
        for (var batch : batches(ids))
            admitted.addAll(admission.admit(workspaceId, accountId, imported(workspaceId, accountId, batch)));
        if (admitted.isEmpty()) return Opening.NONE;
        return new Opening(
                admitted.stream().map(row -> row.ref().itemId()).collect(Collectors.toSet()),
                () -> recheck(workspaceId, accountId, admitted));
    }

    private Set<Long> recheck(long workspaceId, long accountId, List<Admitted> admitted) {
        if (!members.isMember(workspaceId, accountId)) return Set.of();
        var refs = new HashMap<Long, ItemRef>();
        var proofs = new HashSet<Batch>();
        for (var row : admitted) {
            refs.put(row.ref().itemId(), row.ref());
            if (row.proof() != null) proofs.add(row.proof());
        }
        var open = new HashSet<Long>();
        for (var batch : batches(refs.keySet().stream().sorted().toList()))
            for (var row : admission.recheck(workspaceId, accountId, imported(workspaceId, accountId, batch), proofs))
                if (row.ref().equals(refs.get(row.ref().itemId())))
                    open.add(row.ref().itemId());
        return open;
    }

    private List<Candidate> imported(long workspaceId, long accountId, List<Long> ids) {
        return rows.current(workspaceId, accountId, ids.toArray(Long[]::new)).stream()
                .filter(row -> row.sourceTool() != null)
                .toList();
    }

    private static List<List<Long>> batches(List<Long> ids) {
        var batches = new ArrayList<List<Long>>();
        for (int from = 0; from < ids.size(); from += WorkDirectoryIndex.BATCH)
            batches.add(ids.subList(from, Math.min(ids.size(), from + WorkDirectoryIndex.BATCH)));
        return batches;
    }
}
