package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.mentor.basis.SourceKind;
import de.tum.cit.aet.hephaestus.mentor.basis.SourceRoute;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.OutlineDocumentStates;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.spi.ItemSourceAccess;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The basis of a turn's attempt (ADR 0128): each conversation entry whose words the server released to the attempt, at
 * the revision it released. The entries that the attempt stores carry its basis id, so they derive from every source
 * of the basis.
 *
 * <ul>
 *   <li>The server binds a source in the transaction that reads it, and that transaction commits before the bytes
 *       leave: the turn's context ({@link ConversationContextPathBuilder#forTurn}), the entries that its situation
 *       quotes ({@link ConversationSituation#render}) and each {@code search_conversation} call ({@link
 *       ConversationSearch#searchForTurn}). Each reads under a shared lock of the tree's main conversation row,
 *       which every redaction locks first ({@link ConversationRedaction}).
 *   <li>A removal that takes back a source erases every entry whose basis holds it, and every entry derived from those,
 *       in its own transaction ({@link ConversationEntryRepository#redactWithCopies}).
 *   <li>An attempt that ends after a source of its basis was erased stores nothing that the source could shape
 *       ({@link ConversationTurnService#end}).
 * </ul>
 *
 * <p>A basis can also read a source outside the conversation ({@link SourceKind}). Three handoffs bind them: the
 * one that releases the documents archive binds each source whose words a file of it holds ({@link #bindSources}), the
 * one that answers a document fetch binds the sources of that document ({@link #bindFetch}), and the last one of a
 * {@code load_context} binds the loaded repository with its commit ({@link #bindLoad}). {@link #entriesThatReadSources}
 * finds what the attempts that read a source stored: when a mirrored document loses its words, and when a person is
 * erased. When a document loses its words, an attempt that ends later stores nothing ({@link #lostSource}), and the
 * sandboxes of the accounts still reading are revoked ({@link ConversationContextChanges}).
 *
 * <p>The record of an attempt is complete when the server released its context with it ({@link
 * ConversationTurn#getRecordedBasisId}). What an earlier attempt stored follows the copying tool results ({@link
 * ConversationEntryRepository#COPIES_PERSON_DATA}).
 */
@Component
@RequiredArgsConstructor
public class ConversationBasis {

    private final AnswerSourceRepository sourceEdges;
    private final ConversationEntryRepository entries;
    private final ConversationTurnRepository turns;
    private final ConversationRepository conversations;
    private final OutlineDocumentStates outlineDocuments;
    private final ItemIndexService items;
    private final List<ItemSourceAccess> readers;

    /**
     * A source of one prepared context or fetched document, with the path of the document that holds its words. The
     * goal, a result and feedback name their id.
     */
    public record Source(
            SourceKind kind,
            String id,
            String file,
            @Nullable String revision) {
        public Source(SourceKind kind, long id, String file) {
            this(kind, Long.toString(id), file, null);
        }

        /** The person's goal by its id, never its words. */
        public static Source goal(UUID goalId) {
            return new Source(SourceKind.GOAL, goalId.toString(), "", null);
        }

        /** A result or a piece of feedback has no separate revision. */
        public static Source of(SourceKind kind, UUID id, String file) {
            return new Source(kind, id.toString(), file, null);
        }
    }

    /** Binds these entries to the basis. The caller's transaction read them and holds a lock of their tree. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void bind(long workspaceId, UUID basisId, Collection<UUID> entryIds) {
        if (!entryIds.isEmpty()) {
            sourceEdges.bindEntries(workspaceId, basisId, entryIds.toArray(UUID[]::new));
        }
    }

    /**
     * Binds the context's sources to the turn's current attempt, under the shared lock of its tree. The caller is the
     * handoff that releases the archive: it shares the workspace's context fence and holds the sandbox and the turn.
     * An erasure that committed before it is visible, so a document that the build read and that lost its words since
     * refuses the bind: the caller rebuilds the context on current data.
     *
     * @return whether every source still holds its words; nothing is bound otherwise
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean bindSources(long workspaceId, UUID turnId, Collection<Source> sources) {
        var documents = sources.stream()
                .filter(source -> source.kind() == SourceKind.DOCUMENT_ITEM)
                .map(source -> Long.parseLong(source.id()))
                .collect(Collectors.toSet());
        if (!readable(workspaceId, documents)) return false;
        Set<Long> read = sources.stream()
                .filter(source -> source.kind() == SourceKind.OUTLINE_DOCUMENT)
                .map(source -> Long.parseLong(source.id()))
                .collect(Collectors.toSet());
        if (!read.isEmpty()) {
            var owner = turns.findByIdAndWorkspaceId(turnId, workspaceId)
                    .orElseThrow()
                    .getAccountId();
            if (!outlineDocuments.live(workspaceId, owner, read).containsAll(read)) return false;
        }
        UUID attemptBasis = sharedAttemptBasis(workspaceId, turnId);
        if (attemptBasis == null) return true;
        sources.stream()
                .filter(source -> source.kind() == SourceKind.GOAL)
                .forEach(goal -> sourceEdges.bindGoal(workspaceId, attemptBasis, turnId, goal.id()));
        sources.stream()
                .filter(source -> source.kind() != SourceKind.GOAL)
                .collect(Collectors.groupingBy(source -> new ArchiveFile(source.kind(), fileName(source.file()))))
                .forEach((group, named) -> bindDocument(
                        workspaceId, attemptBasis, turnId, group.kind(), SourceRoute.ARCHIVE, group.file(), named));
        turns.findByIdAndWorkspaceId(turnId, workspaceId).orElseThrow().sourcesRecorded();
        return true;
    }

    private void bindDocument(
            long workspaceId,
            UUID attemptBasis,
            UUID turnId,
            SourceKind kind,
            SourceRoute via,
            String file,
            Collection<Source> named) {
        sourceEdges.bindDocument(
                workspaceId,
                attemptBasis,
                turnId,
                kind.name(),
                via.name(),
                file,
                named.stream().map(Source::id).toArray(String[]::new),
                named.stream().map(Source::revision).toArray(String[]::new));
    }

    /** The id of the goal that each of these bases read, by basis. A basis that read none has no entry. */
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Map<UUID, String> goalsOf(long workspaceId, Collection<UUID> basisIds) {
        if (basisIds.isEmpty()) return Map.of();
        return sourceEdges.goalsOf(workspaceId, basisIds).stream()
                .collect(Collectors.toMap(
                        AnswerSourceRepository.GoalRead::getBasis, AnswerSourceRepository.GoalRead::getGoal));
    }

    /**
     * Binds the sources of one fetched document to the turn's current attempt, under the shared lock of its tree. The
     * caller is the handoff that answers the fetch: it shares the workspace's context fence and holds the sandbox and
     * the turn.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void bindFetch(long workspaceId, UUID turnId, Collection<Source> sources) {
        if (sources.isEmpty()) return;
        UUID attemptBasis = sharedAttemptBasis(workspaceId, turnId);
        if (attemptBasis == null) return;
        sources.stream()
                .collect(Collectors.groupingBy(Source::kind))
                .forEach((kind, named) ->
                        bindDocument(workspaceId, attemptBasis, turnId, kind, SourceRoute.FETCH, "", named));
    }

    /** Binds a loaded source at its revision, as {@link #bindFetch} does, in the last handoff before the load streams. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void bindLoad(long workspaceId, UUID turnId, SourceKind kind, long sourceId, String revision) {
        UUID attemptBasis = sharedAttemptBasis(workspaceId, turnId);
        if (attemptBasis == null) return;
        sourceEdges.bindLoad(workspaceId, attemptBasis, turnId, kind.name(), sourceId, revision);
    }

    /** The basis of the turn's current attempt, read under a shared lock of its tree; null before an attempt starts. */
    private @Nullable UUID sharedAttemptBasis(long workspaceId, UUID turnId) {
        ConversationTurn turn = turns.findByIdAndWorkspaceId(turnId, workspaceId)
                .orElseThrow(() -> new IllegalStateException("Conversation turn " + turnId + " is gone"));
        UUID attemptBasis = turn.getBasisId();
        if (attemptBasis == null) return null;
        UUID root = conversations
                .findByIdAndWorkspaceId(turn.getConversationId(), workspaceId)
                .orElseThrow()
                .rootId();
        var _ = conversations.shareByIdAndWorkspaceId(root, workspaceId).orElseThrow();
        return attemptBasis;
    }

    private record ArchiveFile(SourceKind kind, String file) {}

    /** The last path segment, which a {@code read} call's path ends in ({@link AnswerSourceRepository#READ_FILE}). */
    private static String fileName(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /**
     * The entries whose attempt read one of these sources, erased ones too ({@link
     * AnswerSourceRepository#findEntriesThatRead}). It first locks the tree of every turn whose attempt holds a row
     * of one, in id order, as a redaction does, so an attempt that ends meanwhile stored its entries before this read.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<UUID> entriesThatReadSources(long workspaceId, SourceKind kind, Collection<?> sourceIds) {
        if (sourceIds.isEmpty()) return List.of();
        String[] ids = names(sourceIds);
        entries.lockTreesOfSourceReaders(workspaceId, kind.name(), ids);
        return sourceEdges.findEntriesThatRead(workspaceId, kind.name(), ids);
    }

    /** The ids of the sources of this kind that any attempt in the workspace could read. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Set<Long> sourceIds(long workspaceId, SourceKind kind) {
        return sourceEdges.findSources(workspaceId, kind.name()).stream()
                .map(Long::valueOf)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Deletes the rows that name these users, once an erasure took what their readers stored. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void forgetPeople(long workspaceId, Collection<Long> userIds) {
        sourceEdges.deletePeople(workspaceId, names(userIds));
    }

    private static String[] names(Collection<?> ids) {
        return ids.stream().map(Object::toString).toArray(String[]::new);
    }

    /** The results that an answer could read, including deleted ones. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Set<UUID> readResults(long workspaceId) {
        return sourceEdges.findSources(workspaceId, SourceKind.RESULT.name()).stream()
                .map(UUID::fromString)
                .collect(Collectors.toSet());
    }

    /**
     * The entries of the owner's conversations whose attempt read one of these sources, without the locks of {@link
     * #entriesThatReadSources}: what a pending erasure will redact there, which an export of the owner withholds.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<UUID> entriesThatReadSourcesOf(
            long workspaceId, SourceKind kind, Collection<Long> sourceIds, long ownerAccountId) {
        if (sourceIds.isEmpty()) return List.of();
        return sourceEdges.findEntriesThatReadIn(workspaceId, kind.name(), names(sourceIds), ownerAccountId);
    }

    /**
     * Whether a source of the basis was erased after the attempt read it: an entry or a lost document. The
     * caller holds the tree.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lostSource(long workspaceId, long readerAccountId, UUID basisId) {
        return sourceEdges.hasErasedEntry(workspaceId, basisId)
                || lostOutlineDocument(workspaceId, readerAccountId, basisId)
                || !readable(
                        workspaceId, sourceEdges.findSourceIds(workspaceId, basisId, SourceKind.DOCUMENT_ITEM.name()));
    }

    private boolean readable(long workspaceId, Collection<Long> ids) {
        if (ids.isEmpty()) return true;
        var indexed = items.findAllIndexed(workspaceId, ids);
        for (long id : ids) {
            var stored = indexed.get(id);
            if (stored == null || stored.removed()) return false;
            var item = stored.ref();
            if (item.workspaceId() != workspaceId
                    || item.itemId() != id
                    || !item.kind().isDocument()
                    || item.connectionId() == null
                    || ItemSourceAccess.owner(readers, item)
                            .filter(reader -> reader.permits(item, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                            .isEmpty()) return false;
        }
        return true;
    }

    private boolean lostOutlineDocument(long workspaceId, long readerAccountId, UUID basisId) {
        List<Long> read = sourceEdges.findSourceIds(workspaceId, basisId, SourceKind.OUTLINE_DOCUMENT.name());
        return !read.isEmpty()
                && !outlineDocuments.live(workspaceId, readerAccountId, read).containsAll(read);
    }

    /**
     * The accounts whose turns not ended read one of these sources in their current attempt. Call it after {@link
     * #entriesThatReadSources} holds their trees.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Long> accountsStillReading(long workspaceId, SourceKind kind, Collection<Long> sourceIds) {
        if (sourceIds.isEmpty()) return List.of();
        return sourceEdges.findAccountsOfOpenReaders(workspaceId, kind.name(), names(sourceIds));
    }
}
