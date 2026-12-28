package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.work.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Review items read the discussion of their parent pull request. A new comment changes no older entry. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ScmDiscussionEntries implements DiscussionEntries {
    private final ScmDiscussionEntryRepository store;

    @Override
    public Set<Entry> present(ItemRef item, Set<Entry> requested) {
        var source = item.sourceId();
        if (source == null || requested.isEmpty()) return Set.of();
        return store
                .findPresent(
                        item.workspaceId(),
                        item.itemId(),
                        item.kind().value(),
                        source,
                        new ScmDiscussionEntryRepository.Requested(requested))
                .stream()
                .map(row -> new Entry(Kind.valueOf(row.kind()), row.id()))
                .collect(Collectors.toUnmodifiableSet());
    }

    @Override
    public Recording record() {
        return new CapturedReferences();
    }
}
