package de.tum.cit.aet.hephaestus.context.queries;

import de.tum.cit.aet.hephaestus.context.access.spi.WorkReaders;
import de.tum.cit.aet.hephaestus.context.queries.WorkDirectoryRepository.Candidate;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Release the transaction and its owner binding before a reader checks access on the provider. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class WorkDirectoryIndex {
    static final int BATCH = 100;
    private final WorkReaders members;
    private final WorkDirectoryRepository rows;

    public List<Candidate> page(
            long workspaceId, PersonAct act, long before, @Nullable String tool, @Nullable String kind) {
        return rows.page(workspaceId, members.require(act, workspaceId), before, tool, kind, BATCH);
    }

    /** Membership, withdrawal and expiry can change during a provider call. */
    public Map<Long, Candidate> current(long workspaceId, PersonAct act, List<Long> ids) {
        if (ids.isEmpty()) return Map.of();
        return rows.current(workspaceId, members.require(act, workspaceId), ids.toArray(Long[]::new)).stream()
                .collect(Collectors.toMap(Candidate::id, Function.identity()));
    }

    public Optional<Candidate> item(long workspaceId, PersonAct act, long id) {
        return rows.item(workspaceId, members.require(act, workspaceId), id);
    }

    public List<Candidate> children(long workspaceId, PersonAct act, long parent, long before) {
        return rows.children(workspaceId, members.require(act, workspaceId), parent, before, BATCH);
    }
}
