package de.tum.cit.aet.hephaestus.learning.entry;

import de.tum.cit.aet.hephaestus.accounts.identities.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.learning.LearningEntryLinks;
import de.tum.cit.aet.hephaestus.learning.LearningKind;
import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningDraftInfoDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningEntryDTO;
import de.tum.cit.aet.hephaestus.learning.entry.dto.ManagedLearningEntryDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What people read of Learning, and the list that an admin works on. No list asks once for each entry. */
@Service
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class LearningReads {
    private final LearningReadRepository reads;
    private final OwnerScope owners;
    private final AccountReferenceService accounts;
    private final LearningEntryRepository entries;
    private final OfferedTexts catalog;
    private final LearningEntryLinks links;

    /** An entry in its published words, as it is stored. {@link LearningPages} decides who gets its place. */
    public LearningEntryDTO stored(WorkspaceContext ctx, String key) {
        owners.ofWorkspaceJob(ctx.id());
        return reads.entry(ctx.id(), key).orElseThrow(() -> new EntityNotFoundException("Entry", key));
    }

    /** The entries of one kind that are in use, and of one type if it is not null. */
    public List<ListedEntry> inUse(WorkspaceContext ctx, LearningKind kind, @Nullable LearningType type) {
        owners.ofWorkspaceJob(ctx.id());
        return reads.inUse(ctx.id(), kind, type);
    }

    /** Every entry in every state: outcomes, activities and resources. */
    public List<ManagedLearningEntryDTO> managed(WorkspaceContext ctx) {
        owners.ofWorkspaceJob(ctx.id());
        var offered = catalog.words();
        // The version of the last decision, and the words that the catalog has for it now.
        var decided = new HashMap<Long, LearningContentDTO>();
        for (var entry : entries.all(ctx.id())) {
            var words = OfferedTexts.of(entry, offered);
            var version = entry.catalogVersionId();
            if (entry.state() != LearningState.ARCHIVED && words != null && version != null)
                decided.put(version, words);
        }
        var released = entries.versions(ctx.id(), decided.keySet()).values().stream()
                .filter(version -> OfferedTexts.changed(decided.get(version.id()), version.content()))
                .map(LearningEntryRepository.Version::id)
                .collect(Collectors.toSet());
        var rows = reads.managed(ctx.id(), released, links.of(ctx.id()));
        var people = accounts.references(
                ctx.id(),
                rows.stream()
                        .map(LearningReadRepository.Managed::updatedBy)
                        .filter(Objects::nonNull)
                        .collect(Collectors.toSet()));
        return rows.stream()
                .map(row -> {
                    var revision = row.revision();
                    var updatedAt = row.updatedAt();
                    if (revision == null || updatedAt == null) return row.entry();
                    var by = row.updatedBy();
                    return row.entry()
                            .withDraft(
                                    new LearningDraftInfoDTO(revision, updatedAt, by == null ? null : people.get(by)));
                })
                .toList();
    }
}
