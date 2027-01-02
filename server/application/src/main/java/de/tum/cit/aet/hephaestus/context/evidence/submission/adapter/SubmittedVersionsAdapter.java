package de.tum.cit.aet.hephaestus.context.evidence.submission.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedVersionFacts;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedVersionFacts.Lock;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class SubmittedVersionsAdapter implements SubmittedVersions {
    private final CapturedVersionFacts captures;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public State hold(long workspaceId, Ref ref) {
        return read(workspaceId, List.of(ref), Lock.SHARE).getOrDefault(ref, State.ENDED);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void holdAll(long workspaceId, Collection<UUID> versionIds) {
        captures.ofVersions(workspaceId, versionIds, Lock.SHARE);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockWorkspace(long workspaceId) {
        captures.lockWorkspace(workspaceId);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Ref, State> states(long workspaceId, Collection<Ref> refs) {
        return read(workspaceId, refs, Lock.NONE);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Ref, Integer> numbers(long workspaceId, Collection<Ref> refs) {
        var wanted = Set.copyOf(refs);
        return captures.ofVersions(workspaceId, versionIds(refs), Lock.NONE).stream()
                .filter(fact -> wanted.contains(ref(fact)))
                .collect(Collectors.toUnmodifiableMap(
                        SubmittedVersionsAdapter::ref, CapturedVersionFacts.Fact::sequence));
    }

    /** A version is deleted at its end, so one that is not found has ended. */
    private Map<Ref, State> read(long workspaceId, Collection<Ref> refs, Lock lock) {
        var available = captures.ofVersions(workspaceId, versionIds(refs), lock).stream()
                .filter(CapturedVersionFacts.Fact::available)
                .map(SubmittedVersionsAdapter::ref)
                .collect(Collectors.toSet());
        return refs.stream()
                .distinct()
                .collect(Collectors.toMap(
                        Function.identity(), ref -> available.contains(ref) ? State.AVAILABLE : State.ENDED));
    }

    private static Ref ref(CapturedVersionFacts.Fact fact) {
        return new Ref(fact.workId(), fact.versionId());
    }

    private static List<UUID> versionIds(Collection<Ref> refs) {
        return refs.stream().map(Ref::versionId).distinct().toList();
    }
}
