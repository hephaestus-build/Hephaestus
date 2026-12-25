package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPlacePosts;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPostResult;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamThreadSequence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import de.tum.cit.aet.hephaestus.workspaces.redaction.TeamRedactionLock;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

/**
 * The one writer of Hephaestus's messages in team threads. The order of its locks: the team, the versions and then the
 * results among the sources, and the thread; with a message among the sources, the team redaction lock in shared mode
 * after the thread. It writes nothing that the database would refuse from a plain statement, and it hides no refusal.
 * A source that does not stand ends the post with {@link TeamPlacePosts.SourceNotStanding}: the writer checks every
 * source by the database's own rule before the message, and a change that commits after that check meets the same rule
 * at the source's insert.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamPlaceWriter implements TeamPlacePosts, TeamThreadSequence {

    /** How long {@code tryPost} waits where the database can skip no row, such as at a thread that another creates. */
    private static final String TRY_LOCK_TIMEOUT = "200ms";

    /** The message of {@code admit_team_message_source()} for a target that does not stand. */
    private static final String NOT_STANDING = "a source names a standing target of the team of its message";

    private final TeamPlaceRepository store;
    private final ProjectTeams teams;
    private final SubmittedVersions versions;
    private final Results results;
    private final TeamRedactionLock redaction;
    private final ObjectMapper mapper;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public long next(long workspaceId, UUID threadId) {
        return take(workspaceId, threadId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID open(long workspaceId, UUID teamId, UUID reviewId) {
        createThreadIfMissing(workspaceId, teamId, reviewId);
        return store.findThread(workspaceId, teamId, reviewId).orElseThrow();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public TeamPostResult post(TeamPost post) {
        requireReadCommitted();
        // A repeat takes no thread lock and creates nothing, also after the team was removed.
        var asked = answerToRequest(post);
        if (asked.isPresent()) return asked.get();
        var team = teams.hold(post.workspaceId(), post.teamId());
        if (post.content() instanceof TeamPost.Composed && !team.equals(Optional.of(ProjectTeams.Hold.STANDING))) {
            throw new IllegalStateException("A composed team message needs a standing project team");
        }
        // Before the thread: a redaction takes these rows first and the messages after them. Only the team's own rows:
        // the database refuses another team's source, and the post must not wait for it first.
        versions.holdAll(post.workspaceId(), post.teamId(), ids(post, TeamMessageSourceKind.VERSION));
        var held = results.holdForTeam(
                post.workspaceId(),
                post.teamId(),
                ids(post, TeamMessageSourceKind.RESULT),
                ids(post, TeamMessageSourceKind.PROBLEM));
        boolean created = createThreadIfMissing(post.workspaceId(), post.teamId(), post.reviewId());
        var thread = store.lockThread(post.workspaceId(), post.teamId(), post.reviewId())
                .orElseThrow();
        return writeInto(post, thread, created, held);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public TeamPostResult tryPost(TeamPost post) {
        if (!(post.content() instanceof TeamPost.NotComposed)) {
            throw new IllegalArgumentException("Only a message without content is posted without waiting");
        }
        requireReadCommitted();
        var asked = answerToRequest(post);
        if (asked.isPresent()) return asked.get();
        String patience = store.findLockBound();
        store.boundLocks(TRY_LOCK_TIMEOUT);
        TeamPostResult result;
        try {
            result = writeIfFree(post);
        } catch (DataAccessException failure) {
            // The failed statement ends the transaction, so the setting goes with it.
            if (isLockTimeout(failure)) return new TeamPostResult.Busy();
            throw failure;
        }
        store.boundLocks(patience);
        return result;
    }

    private TeamPostResult writeIfFree(TeamPost post) {
        if (teams.tryHold(post.workspaceId(), post.teamId()).isEmpty()) return new TeamPostResult.Busy();
        boolean created = createThreadIfMissing(post.workspaceId(), post.teamId(), post.reviewId());
        return store.tryLockThread(post.workspaceId(), post.teamId(), post.reviewId())
                .map(thread -> writeInto(post, thread, created, Map.of()))
                .orElseGet(TeamPostResult.Busy::new);
    }

    /**
     * Creates the thread of the review unless it has one, and says whether this call did. It does not insert beside an
     * existing thread: such an insert waits for a writer of that row.
     */
    private boolean createThreadIfMissing(long workspaceId, UUID teamId, UUID reviewId) {
        return store.findThread(workspaceId, teamId, reviewId).isEmpty()
                && store.insertThreadIfAbsent(workspaceId, teamId, reviewId) == 1;
    }

    /**
     * Writes into the locked thread. A new thread that gets no message goes again: a request that another review took
     * while this call waited must leave nothing behind.
     */
    private TeamPostResult writeInto(TeamPost post, UUID thread, boolean created, Map<UUID, Results.Held> held) {
        var result = write(post, thread, held);
        if (created && !(result instanceof TeamPostResult.Written)) {
            store.deleteThread(post.workspaceId(), thread);
        }
        return result;
    }

    /** Writes under the thread lock, unless a post that committed before the lock already holds the place. */
    private TeamPostResult write(TeamPost post, UUID thread, Map<UUID, Results.Held> held) {
        var asked = answerToRequest(post);
        if (asked.isPresent()) return asked.get();
        var digest = digest(post.content());
        if (post.kind() == TeamMessageKind.REVIEW_FEEDBACK) {
            var feedback = store.findFeedback(post.workspaceId(), thread);
            if (feedback.isPresent()) {
                var stored = feedback.get();
                return stored.status().equals(status(post.content())) && Objects.equals(stored.bodyDigest(), digest)
                        ? alreadyPosted(stored)
                        : new TeamPostResult.Conflict();
            }
        }
        // A redaction takes this lock before its first message, and the database locks a message that is a source.
        if (!ids(post, TeamMessageSourceKind.MESSAGE).isEmpty()) {
            redaction.share(TeamRedactionLock.Taker.TEAM_MESSAGE_WRITER);
        }
        String sources = mapper.writeValueAsString(rows(post.sources()));
        if (!post.sources().isEmpty()) {
            var gone = store.findNotStanding(post.workspaceId(), post.teamId(), sources);
            if (!gone.isEmpty()) {
                throw new TeamPlacePosts.SourceNotStanding("Sources of kinds " + gone + " do not stand", null);
            }
        }
        // A repeat keeps its original answer even when a result has since been marked.
        if (!held.values().stream().allMatch(Results.Held::hasUnmarkedText)) {
            throw new TeamPlacePosts.SourceNotStanding("A result of the post no longer stands", null);
        }
        UUID id = UUID.randomUUID();
        long seq = take(post.workspaceId(), thread);
        var composed = post.content() instanceof TeamPost.Composed content ? content : null;
        var choice = composed == null ? null : composed.choice();
        store.insertMessage(new TeamPlaceRepository.NewMessage(
                id,
                post.workspaceId(),
                post.teamId(),
                thread,
                seq,
                post.kind().name(),
                post.requestId(),
                status(post.content()),
                composed == null ? null : composed.body(),
                digest,
                choice == null ? null : choice.problemId(),
                choice == null ? null : choice.practiceId(),
                choice == null ? null : choice.problemIdentity(),
                choice == null
                        ? null
                        : mapper.writeValueAsString(
                                Map.of("options", choice.options(), "citationOrdinals", choice.citationOrdinals())),
                composed == null || composed.revisits().isEmpty()
                        ? null
                        : mapper.writeValueAsString(composed.revisits())));
        if (!post.sources().isEmpty()) {
            try {
                store.insertSources(post.workspaceId(), post.teamId(), id, sources);
            } catch (DataIntegrityViolationException refused) {
                if (isNotStanding(refused)) {
                    throw new TeamPlacePosts.SourceNotStanding("A source stopped standing before its insert", refused);
                }
                throw refused;
            }
        }
        return new TeamPostResult.Written(id, thread, seq);
    }

    /** The answer to a request that already has its message. A redacted one has no body left to compare. */
    private Optional<TeamPostResult> answerToRequest(TeamPost post) {
        return store.findByRequest(post.workspaceId(), post.requestId()).map(stored -> {
            boolean same = stored.reviewId().equals(post.reviewId())
                    && stored.teamId().equals(post.teamId())
                    && stored.kind().equals(post.kind().name())
                    && stored.status().equals(status(post.content()))
                    && (stored.bodyDigest() == null || stored.bodyDigest().equals(digest(post.content())));
            return same ? alreadyPosted(stored) : new TeamPostResult.Conflict();
        });
    }

    private static TeamPostResult alreadyPosted(TeamPlaceRepository.Posted stored) {
        return new TeamPostResult.AlreadyPosted(stored.id(), stored.threadId(), stored.seq());
    }

    private static String status(TeamPost.Content content) {
        return (content instanceof TeamPost.Composed ? TeamMessageStatus.COMPOSED : TeamMessageStatus.NOT_COMPOSED)
                .name();
    }

    private static @Nullable String digest(TeamPost.Content content) {
        if (!(content instanceof TeamPost.Composed composed)) return null;
        try {
            var sha256 = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(sha256.digest(composed.body().getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException missing) {
            throw new IllegalStateException(missing);
        }
    }

    private static List<UUID> ids(TeamPost post, TeamMessageSourceKind kind) {
        return post.sources().stream()
                .filter(source -> source.kind() == kind)
                .map(TeamPost.Source::id)
                .distinct()
                .toList();
    }

    private static List<TeamPlaceRepository.NewSource> rows(List<TeamPost.Source> sources) {
        return sources.stream()
                .map(source -> new TeamPlaceRepository.NewSource(
                        source.ordinal(),
                        source.kind().name(),
                        source.id().toString(),
                        source.revision(),
                        source.at(),
                        source.cited(),
                        source.anchor() == null ? null : source.anchor().snapshotId(),
                        source.anchor() == null ? null : source.anchor().elementId()))
                .toList();
    }

    private long take(long workspaceId, UUID threadId) {
        return store.advance(workspaceId, threadId)
                .orElseThrow(() -> new IllegalStateException("The workspace has no such team thread"));
    }

    private void requireReadCommitted() {
        if (!"read committed".equals(store.findIsolation())) {
            throw new IllegalStateException("A post to a team thread requires READ COMMITTED");
        }
    }

    /** Only the admission trigger's refusal of a target that does not stand, not any other check of the insert. */
    private static boolean isNotStanding(DataIntegrityViolationException failure) {
        if (!(NestedExceptionUtils.getMostSpecificCause(failure) instanceof SQLException cause)) return false;
        @Nullable String message = cause.getMessage();
        return "23514".equals(cause.getSQLState()) && message != null && message.contains(NOT_STANDING);
    }

    private static boolean isLockTimeout(DataAccessException failure) {
        return NestedExceptionUtils.getMostSpecificCause(failure) instanceof SQLException cause
                && "55P03".equals(cause.getSQLState());
    }
}
