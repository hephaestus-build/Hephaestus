package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.OutlineDocumentStates;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.AdviceRevisionTexts;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.SubmittedVersions;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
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
 *       ConversationEntryService#searchForTurn}). Each reads under a shared lock of the tree's main conversation row,
 *       which every redaction locks first ({@link ConversationRedaction}).
 *   <li>A removal that takes back a source erases every entry whose basis holds it, and every entry derived from those,
 *       in its own transaction ({@link ConversationEntryRepository#redactWithCopies}).
 *   <li>An attempt that ends after a source of its basis was erased stores nothing that the source could shape
 *       ({@link ConversationTurnService#end}).
 * </ul>
 *
 * <p>A basis can also read an advice revision ({@link BasisAdviceEdge}): the conversation read that hands advice to an
 * attempt binds its exact revision id ({@link #bindAdvice}) before the advice leaves. When the revision loses its text
 * to an erasure or a withdrawal, {@link #entriesThatReadAdvice} finds what the attempts stored, and an attempt still
 * running stores nothing that the advice could shape ({@link #lostSource}).
 *
 * <p>A basis can also read a source outside the conversation ({@link BasisSourceEdge}): the handoff that releases the
 * documents archive binds each mirrored document whose words a file of it holds ({@link #bindSources}). When the
 * document loses its words, {@link #entriesThatReadSources} finds what the attempts that opened the file stored. An
 * attempt that ends later stores nothing ({@link #lostSource}), and the sandboxes of the accounts still reading are
 * revoked ({@link ConversationContextChanges}).
 *
 * <p>The handoff that answers a document fetch binds the repositories whose words the document holds, and the last
 * handoff of a {@code load_context} binds the loaded repository with its commit ({@link #bindFetch}, {@link #bindLoad}). Nothing erases
 * them on a repository's removal yet. The archive's repository files are not bound yet. Until both are, their copies
 * still follow the copying tool results ({@link ConversationEntryRepository#COPIES_PERSON_DATA}).
 */
@Component
@RequiredArgsConstructor
public class ConversationBasis {

    private final BasisEdgeRepository edges;
    private final BasisAdviceEdgeRepository adviceEdges;
    private final BasisSourceEdgeRepository sourceEdges;
    private final ConversationEntryRepository entries;
    private final ConversationTurnRepository turns;
    private final ConversationRepository conversations;
    private final AdviceRevisionTexts adviceTexts;
    private final OutlineDocumentStates outlineDocuments;
    // Only the server reads submitted team work. Constructing the basis for redaction must not also
    // construct the assessment and repository clients that a turn with team work needs.
    private final ObjectProvider<TeamEvidenceAccess> teamEvidence;

    /**
     * A source of one prepared context. A document names its archive path. Team work names its submitted version.
     */
    public record Source(
            BasisSourceEdge.SourceKind kind,
            long id,
            String file,
            @Nullable String revision) {
        public Source(BasisSourceEdge.SourceKind kind, long id, String file) {
            this(kind, id, file, null);
        }

        Source(SubmittedVersions.Ref work) {
            this(
                    BasisSourceEdge.SourceKind.TEAM_EVIDENCE,
                    work.teamItemId(),
                    "",
                    work.versionId().toString());
        }
    }

    /** Binds these entries to the basis. The caller's transaction read them and holds a lock of their tree. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void bind(long workspaceId, UUID basisId, Collection<UUID> entryIds) {
        if (!entryIds.isEmpty()) {
            edges.bindEntries(workspaceId, basisId, entryIds.toArray(UUID[]::new));
        }
    }

    /**
     * Binds these advice revisions to the basis. The caller's transaction locked them with {@link
     * AdviceRevisionTexts#lockWithText}, which returned them, then locked the attempt's tree ({@code FOR SHARE}), as the
     * redaction and its listener lock them in that order, and read them under both. An erasure that waits finds this
     * row, and one that committed first left no text to read.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void bindAdvice(long workspaceId, UUID basisId, Collection<UUID> lockedRevisionIds) {
        if (!lockedRevisionIds.isEmpty()) {
            adviceEdges.bindRevisions(workspaceId, basisId, lockedRevisionIds.toArray(UUID[]::new));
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
        if (sources.isEmpty()) return true;
        // Only this build knows whether its situation carries team text. A refused build must leave no edge
        // for the next build of the same attempt, which may have withheld every attachment.
        var team = sources.stream()
                .filter(source -> source.kind() == BasisSourceEdge.SourceKind.TEAM_EVIDENCE)
                .findFirst()
                .orElse(null);
        if (team != null) {
            var turn = turns.findByIdAndWorkspaceId(turnId, workspaceId).orElseThrow();
            holdTeamEvidence(turn);
            if (!teamEvidence.getObject().stillAvailable(turn, team.id(), team.revision())) return false;
        }
        Set<Long> read = sources.stream()
                .filter(source -> source.kind() == BasisSourceEdge.SourceKind.OUTLINE_DOCUMENT)
                .map(Source::id)
                .collect(Collectors.toSet());
        if (!read.isEmpty() && !outlineDocuments.live(workspaceId, read).containsAll(read)) return false;
        UUID attemptBasis = sharedAttemptBasis(workspaceId, turnId);
        if (attemptBasis == null) return team == null;
        // The handoff holds the tree here. Revocation of copies already stored belongs to #5881.
        if (team != null) {
            sourceEdges.bindTeamEvidence(
                    workspaceId, attemptBasis, turnId, team.id(), Objects.requireNonNull(team.revision()));
        }
        sources.stream()
                .filter(source -> source.kind() != BasisSourceEdge.SourceKind.TEAM_EVIDENCE)
                .collect(Collectors.groupingBy(
                        source -> new ArchiveFile(source.kind(), fileName(source.file())),
                        Collectors.mapping(Source::id, Collectors.toCollection(TreeSet::new))))
                .forEach((group, ids) -> sourceEdges.bindArchiveFile(
                        workspaceId,
                        attemptBasis,
                        turnId,
                        group.kind().name(),
                        group.file(),
                        ids.toArray(Long[]::new)));
        return true;
    }

    /**
     * Binds the sources of one fetched document to the turn's current attempt, under the shared lock of its tree. The
     * caller is the handoff that answers the fetch: it shares the workspace's context fence and holds the sandbox and
     * the turn.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void bindFetch(long workspaceId, UUID turnId, BasisSourceEdge.SourceKind kind, Collection<Long> sourceIds) {
        if (sourceIds.isEmpty()) return;
        UUID attemptBasis = sharedAttemptBasis(workspaceId, turnId);
        if (attemptBasis == null) return;
        sourceEdges.bindFetch(
                workspaceId, attemptBasis, turnId, kind.name(), new TreeSet<>(sourceIds).toArray(Long[]::new));
    }

    /** Binds a loaded source at its revision, as {@link #bindFetch} does, in the last handoff before the load streams. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void bindLoad(
            long workspaceId, UUID turnId, BasisSourceEdge.SourceKind kind, long sourceId, String revision) {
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

    private record ArchiveFile(BasisSourceEdge.SourceKind kind, String file) {}

    /** The last path segment, which a {@code read} call's path ends in ({@link BasisSourceEdgeRepository#READ_FILE}). */
    private static String fileName(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /**
     * The entries whose attempt read one of these sources, erased ones too ({@link
     * BasisSourceEdgeRepository#findEntriesThatRead}). It first locks the tree of every turn whose attempt holds a row
     * of one, in id order, as a redaction does, so an attempt that ends meanwhile stored its entries before this read.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<UUID> entriesThatReadSources(
            long workspaceId, BasisSourceEdge.SourceKind kind, Collection<Long> sourceIds) {
        if (sourceIds.isEmpty()) return List.of();
        Long[] ids = sourceIds.toArray(Long[]::new);
        entries.lockTreesOfSourceReaders(workspaceId, kind.name(), ids);
        return sourceEdges.findEntriesThatRead(workspaceId, kind.name(), ids);
    }

    /**
     * The entries of the owner's conversations whose attempt read one of these sources, without the locks of {@link
     * #entriesThatReadSources}: what a pending erasure will redact there, which an export of the owner withholds.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<UUID> entriesThatReadSourcesOf(
            long workspaceId, BasisSourceEdge.SourceKind kind, Collection<Long> sourceIds, long ownerAccountId) {
        if (sourceIds.isEmpty()) return List.of();
        return sourceEdges.findEntriesThatReadIn(
                workspaceId, kind.name(), sourceIds.toArray(Long[]::new), ownerAccountId);
    }

    /**
     * Whether a source of the basis was erased after the attempt read it: an entry, an advice revision that lost its
     * text, a lost Outline document, or team evidence the asker can no longer read. The caller holds the tree.
     * This checks only bound sources. At the end, the turn also tells us if a required attachment never reached the model.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean lostSource(long workspaceId, UUID basisId) {
        return lostSource(workspaceId, basisId, false);
    }

    void holdTeamEvidence(ConversationTurn turn) {
        if (!turn.getAnchors().isEmpty()) teamEvidence.getObject().hold(turn);
    }

    /** A question with attachments also fails if the build could not supply all of them. */
    boolean lostSource(long workspaceId, UUID basisId, boolean attached) {
        if (edges.hasErasedEntry(workspaceId, basisId)
                || adviceTexts.anyWithoutText(workspaceId, adviceEdges.revisionsOf(workspaceId, basisId))
                || lostOutlineDocument(workspaceId, basisId)) return true;
        var edge = sourceEdges.teamEvidence(workspaceId, basisId);
        if (edge.isEmpty()) return attached;
        var source = edge.get();
        return turns.findByIdAndWorkspaceId(source.getTurnId(), workspaceId)
                .filter(turn -> basisId.equals(turn.getBasisId()))
                .filter(turn -> teamEvidence
                        .getObject()
                        .stillAvailable(turn, source.getKey().getSourceId(), source.getSourceRevision()))
                .isEmpty();
    }

    private boolean lostOutlineDocument(long workspaceId, UUID basisId) {
        List<Long> read =
                sourceEdges.findSourceIds(workspaceId, basisId, BasisSourceEdge.SourceKind.OUTLINE_DOCUMENT.name());
        return !read.isEmpty() && !outlineDocuments.live(workspaceId, read).containsAll(read);
    }

    /**
     * The accounts whose turns not ended read one of these sources in their current attempt. Call it after {@link
     * #entriesThatReadSources} holds their trees.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Long> accountsStillReading(
            long workspaceId, BasisSourceEdge.SourceKind kind, Collection<Long> sourceIds) {
        if (sourceIds.isEmpty()) return List.of();
        return sourceEdges.findAccountsOfOpenReaders(workspaceId, kind.name(), sourceIds.toArray(Long[]::new));
    }

    /**
     * The entries whose basis read one of these advice revisions, erased ones too. It first locks the tree of every turn
     * whose attempt read one, in id order, as a redaction does, so an attempt that ends meanwhile either stored its
     * entries before this read or finds the revision without text ({@link #lostSource}).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<UUID> entriesThatReadAdvice(long workspaceId, Collection<UUID> revisionIds) {
        if (revisionIds.isEmpty()) return List.of();
        UUID[] ids = revisionIds.toArray(UUID[]::new);
        entries.lockTreesOfAdviceReaders(workspaceId, ids);
        return adviceEdges.findEntriesThatRead(workspaceId, ids);
    }
}
