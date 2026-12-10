package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.ReplyCoverage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class ReplyCoverageStore implements ReplyCoverage {
    private final ReplyCoverageRepository rows;

    @Override
    public Cover cover(long workspaceId, String deliveryKey, List<Source> sources) {
        if (sources.size() > 10) throw new IllegalArgumentException("An answer covers at most 10 sources");
        var sorted = sources.stream()
                .distinct()
                .sorted(Comparator.comparing(Source::sourceKey))
                .toList();
        // The source's request serializes coverage even when there is no coverage row yet.
        for (Source source : sorted) lockRequest(workspaceId, source);
        Map<String, String> conflicts = new LinkedHashMap<>();
        var missing = new ArrayList<Source>();
        for (Source source : sorted) {
            var key = rows.findKey(workspaceId, source.sourceKey());
            if (key.isEmpty()) missing.add(source);
            else if (!deliveryKey.equals(key.get())) conflicts.put(source.sourceKey(), key.get());
        }
        if (!conflicts.isEmpty()) return new AlreadyAnswered(Map.copyOf(conflicts));
        for (Source source : missing) insert(workspaceId, deliveryKey, null, source);
        return new Covered();
    }

    @Override
    public void markPosted(long workspaceId, String deliveryKey, String postTs) {
        Map<String, UUID> locked = new LinkedHashMap<>();
        for (String sourceKey :
                rows.findSourceKeys(workspaceId, deliveryKey).stream().sorted().toList()) {
            rows.lockCoveredRequest(workspaceId, sourceKey, deliveryKey)
                    .ifPresent(requestId -> locked.put(sourceKey, requestId));
        }
        locked.forEach(
                (sourceKey, requestId) -> rows.markPosted(workspaceId, sourceKey, deliveryKey, requestId, postTs));
    }

    @Override
    public boolean uncover(long workspaceId, String sourceKey, String deliveryKey) {
        var request = rows.lockCoveredRequest(workspaceId, sourceKey, deliveryKey);
        return request.isPresent() && rows.uncover(workspaceId, sourceKey, deliveryKey, request.get()) == 1;
    }

    @Override
    public Recovery recoverPosted(long workspaceId, String deliveryKey, String postTs, Source source) {
        lockRequest(workspaceId, source);
        var key = rows.findKey(workspaceId, source.sourceKey());
        if (key.isEmpty()) {
            insert(workspaceId, deliveryKey, postTs, source);
            return Recovery.RESTORED;
        }
        if (!deliveryKey.equals(key.get())) return Recovery.CONFLICT;
        rows.updatePost(workspaceId, source.sourceKey(), postTs);
        return Recovery.ALREADY;
    }

    private void lockRequest(long workspaceId, Source source) {
        if (rows.lockRequest(workspaceId, source.accountId(), source.requestId())
                .isEmpty()) throw new IllegalStateException("The mentor request for this Slack source is unavailable.");
    }

    private void insert(long workspaceId, String deliveryKey, @Nullable String postTs, Source source) {
        if (rows.insert(workspaceId, source.sourceKey(), source.accountId(), source.requestId(), deliveryKey, postTs)
                != 1) throw new IllegalStateException("Coverage changed while the source's mentor request was locked.");
    }
}
