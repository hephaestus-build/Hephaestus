package de.tum.cit.aet.hephaestus.context.queries;

import de.tum.cit.aet.hephaestus.context.entities.items.contract.OpenableItems;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemReferenceSource.Batch;
import de.tum.cit.aet.hephaestus.context.queries.WorkAdmission.Admitted;
import de.tum.cit.aet.hephaestus.context.queries.WorkDirectoryRepository.Candidate;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * It takes an account and no {@code PersonAct}, because a Mentor tool acts for the person of its turn without a
 * sign-in. Work that a member submitted opens for that member only.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
class OpenableWork implements OpenableItems {
    private final StandingWorkspaceAccess members;
    private final Rows rows;
    private final WorkAdmission admission;

    @Override
    public Opening open(long workspaceId, long accountId, Collection<Long> itemIds) {
        return open(workspaceId, accountId, itemIds, UnaryOperator.identity());
    }

    @Override
    public Opening through(long workspaceId, long accountId, @Nullable Long connectionId, Collection<Long> itemIds) {
        return open(
                workspaceId,
                accountId,
                itemIds,
                candidates -> candidates.stream()
                        .flatMap(row -> row.through(connectionId).stream())
                        .toList());
    }

    private Opening open(
            long workspaceId, long accountId, Collection<Long> itemIds, UnaryOperator<List<Candidate>> select) {
        var ids = itemIds.stream().distinct().sorted().toList();
        if (ids.isEmpty() || !members.isMember(workspaceId, accountId)) return Opened.NONE;
        var admitted = new ArrayList<Admitted>();
        for (var batch : batches(ids))
            admitted.addAll(
                    admission.admit(workspaceId, accountId, select.apply(rows.current(workspaceId, accountId, batch))));
        if (admitted.isEmpty()) return Opened.NONE;
        var revisions = new HashMap<Long, String>();
        for (var row : admitted) {
            var revision = row.revision();
            if (revision != null) revisions.put(row.ref().itemId(), revision);
        }
        return new Opened(
                admitted.stream().map(row -> row.ref().itemId()).collect(Collectors.toSet()),
                revisions,
                () -> recheck(workspaceId, accountId, admitted, select));
    }

    private Set<Long> recheck(
            long workspaceId, long accountId, List<Admitted> admitted, UnaryOperator<List<Candidate>> select) {
        if (!members.isMember(workspaceId, accountId)) return Set.of();
        var refs = new HashMap<Long, ItemRef>();
        var proofs = new HashSet<Batch>();
        for (var row : admitted) {
            refs.put(row.ref().itemId(), row.ref());
            if (row.proof() != null) proofs.add(row.proof());
        }
        var open = new HashSet<Long>();
        for (var batch : batches(refs.keySet().stream().sorted().toList()))
            for (var row : admission.recheck(
                    workspaceId, accountId, select.apply(rows.current(workspaceId, accountId, batch)), proofs))
                if (row.ref().equals(refs.get(row.ref().itemId())))
                    open.add(row.ref().itemId());
        return open;
    }

    private static List<List<Long>> batches(List<Long> ids) {
        var batches = new ArrayList<List<Long>>();
        for (int from = 0; from < ids.size(); from += WorkDirectoryIndex.BATCH)
            batches.add(ids.subList(from, Math.min(ids.size(), from + WorkDirectoryIndex.BATCH)));
        return batches;
    }

    private record Opened(Set<Long> items, Map<Long, String> revisions, Supplier<Set<Long>> again) implements Opening {
        private static final Opened NONE = new Opened(Set.of(), Map.of(), Set::of);

        @Override
        public Set<Long> recheck() {
            return again.get();
        }
    }

    /** The submitted versions are the rows of their sender, so each read names the reader as the owner. */
    @Service
    @ConditionalOnServerRole
    @OwnerScope.StoredOwnerOperation
    @RequiredArgsConstructor
    static class Rows {
        private final WorkDirectoryRepository directory;
        private final OwnerScope owners;

        @Transactional(readOnly = true)
        public List<Candidate> current(long workspaceId, long accountId, List<Long> ids) {
            owners.ofJob(accountId);
            return directory.current(workspaceId, accountId, ids.toArray(Long[]::new));
        }
    }
}
