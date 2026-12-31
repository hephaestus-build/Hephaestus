package de.tum.cit.aet.hephaestus.work.integrations.gitlab.common;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.dto.GitLabWebhookLabel;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.common.dto.GitLabWebhookUser;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.user.GitLabUserService;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.LabelIdUtils;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.PostgresStringUtils;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoField;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Base class for GitLab entity processors with shared helper methods.
 * <p>
 * Provides common functionality for finding or creating related entities
 * (users, labels) that is shared across GitLab Issue, MR, and Note processors.
 * <p>
 * GitLab entity IDs are stored as {@code nativeId} values alongside a
 * {@code provider_id} FK to the git_provider table, preventing cross-provider
 * collisions. Synthetic label IDs use negative deterministic hashes to avoid
 * colliding with real provider-assigned IDs.
 */
public abstract class BaseGitLabProcessor {

    private static final Logger log = LoggerFactory.getLogger(BaseGitLabProcessor.class);

    /**
     * Formatter for GitLab webhook timestamps: {@code "yyyy-MM-dd HH:mm:ss Z"}.
     * <p>
     * GitLab webhooks use a non-ISO timestamp format. Example: {@code "2026-01-31 19:03:35 +0100"}.
     * The GraphQL API uses standard ISO-8601. This formatter handles the webhook format
     * while {@link OffsetDateTime#parse} handles the ISO-8601 format.
     */
    private static final DateTimeFormatter GITLAB_WEBHOOK_TIMESTAMP = new DateTimeFormatterBuilder()
            .appendPattern("yyyy-MM-dd HH:mm:ss")
            .optionalStart()
            .appendPattern(" ")
            .appendOffset("+HHmm", "+0000")
            .optionalEnd()
            .parseDefaulting(ChronoField.OFFSET_SECONDS, 0)
            .toFormatter();

    protected final GitLabUserService gitLabUserService;
    protected final UserRepository userRepository;
    protected final LabelRepository labelRepository;

    protected BaseGitLabProcessor(
            GitLabUserService gitLabUserService, UserRepository userRepository, LabelRepository labelRepository) {
        this.gitLabUserService = gitLabUserService;
        this.userRepository = userRepository;
        this.labelRepository = labelRepository;
    }

    // User Resolution

    /**
     * Finds or creates a user from webhook data.
     * <p>
     * Delegates to {@link GitLabUserService#findOrCreateUser(GitLabWebhookUser, Long)}.
     */
    @Nullable
    protected User findOrCreateUser(@Nullable GitLabWebhookUser dto, Long providerId) {
        return gitLabUserService.findOrCreateUser(dto, providerId);
    }

    /**
     * Finds or creates a user from GraphQL data wrapped in a {@link GitLabUserLookup}.
     * <p>
     * Callers with access to the {@code GitLabUserFields} GraphQL fragment should populate
     * {@link GitLabUserLookup#publicEmail()} so downstream commit-author resolution can
     * match the user by email.
     */
    @Nullable
    public User findOrCreateUser(GitLabUserLookup lookup, Long providerId) {
        return gitLabUserService.findOrCreateUser(lookup, providerId);
    }

    /** As {@link #findOrCreateUser(GitLabUserLookup, Long)}, for the author of an item (#6208). */
    @Nullable
    public User findOrCreateAuthor(GitLabUserLookup lookup, Long providerId) {
        User user = findOrCreateUser(lookup, providerId);
        return user != null ? user : gitLabUserService.erasedAuthor(GitLabUserService.userId(lookup), providerId);
    }

    /**
     * The author that a webhook names by native ID, for an item, a note, or a note's parent. The envelope {@code user}
     * is who acted, which for an edit is the editor, so it is the author only when the IDs match. The route admission
     * fetches every named author's profile, so the author is stored as GitLab reports them, else the stored user with
     * that ID. No author ID names nobody: the actor never stands in (#6206). An erased author is their empty row, also
     * when GitLab no longer reports them (#6208).
     */
    @Nullable
    protected User findAuthor(@Nullable Long authorId, @Nullable GitLabWebhookUser actor, Long providerId) {
        if (authorId == null) {
            return null;
        }
        User author = actor != null && authorId.equals(actor.id())
                ? findOrCreateUser(actor, providerId)
                : reportedOrStored(authorId, providerId);
        return author != null ? author : gitLabUserService.erasedAuthor(authorId, providerId);
    }

    private @Nullable User reportedOrStored(Long authorId, Long providerId) {
        User reported = gitLabUserService.findOrCreateReportedUser(authorId, providerId);
        return reported != null
                ? reported
                : userRepository
                        .findByNativeIdAndProviderId(authorId, providerId)
                        .orElse(null);
    }

    /**
     * Whether GitLab names an erased person as a note's author. Their new note is stored on no path, as a refresh links
     * an erased person to nothing again (#6188). Their stored note keeps no author and no words, as their erasure leaves
     * it. The caller counts the note as handled.
     */
    public boolean skipsNoteOfErasedAuthor(@Nullable Long authorId, Long providerId) {
        return skipped(gitLabUserService.erased(providerId, authorId));
    }

    /** {@link #skipsNoteOfErasedAuthor(Long, Long)} for a note that a sync reads. */
    public boolean skipsNoteOfErasedAuthor(@Nullable GitLabUserLookup author, Long providerId) {
        return skipped(author != null && gitLabUserService.isErased(author, providerId));
    }

    /**
     * Whether GitLab's author of a stored note replaces the stored one. GitLab knows who wrote a note, so its author
     * corrects a stored author that differs, such as an editor that an earlier release stored. A caller with no resolved
     * author keeps the stored one (#6206).
     */
    public static boolean replacesAuthor(User author, @Nullable User stored) {
        return stored == null || !Objects.equals(author.getId(), stored.getId());
    }

    /**
     * Logs an erased author's skipped note with its reason only: the line carries no content and no ID. Each sync reads
     * the note again, so the line is DEBUG. A writer checks again right before it saves, as an erasure can commit after
     * the first check (#6206).
     */
    public static boolean skipped(boolean erasedAuthor) {
        if (erasedAuthor) log.debug("Skipped note: reason=erasedAuthor");
        return erasedAuthor;
    }

    /**
     * Whether GitLab's user ID names an erased person, without the skip log. A writer that withheld a note on its last
     * check returns null, and its caller tells the withheld note from a missing one by this: an erasure never ends.
     */
    public boolean erased(Long providerId, @Nullable Long nativeId) {
        return gitLabUserService.erased(providerId, nativeId);
    }

    /** Whether a listed user is an erased person, whom an item refresh links to nothing again (#6188). */
    public boolean isErased(GitLabUserLookup lookup, Long providerId) {
        return gitLabUserService.isErased(lookup, providerId);
    }

    // Label Resolution

    /**
     * Finds or creates a label from webhook data.
     */
    @Nullable
    protected Label findOrCreateLabel(@Nullable GitLabWebhookLabel dto, Repository repository) {
        if (dto == null || dto.title() == null || dto.title().isBlank()) {
            return null;
        }

        Optional<Label> existing = labelRepository.findByRepositoryIdAndName(repository.getId(), dto.title());
        if (existing.isPresent()) {
            return existing.get();
        }

        long nativeId = dto.id() != null
                ? GitLabSyncConstants.toEntityId(dto.id())
                : generateDeterministicLabelId(repository.getId(), dto.title());
        Long providerId = repository.getProviderId();

        labelRepository.insertIfAbsent(
                nativeId, Objects.requireNonNull(providerId), dto.title(), dto.color(), repository.getId());
        return labelRepository
                .findByRepositoryIdAndName(repository.getId(), dto.title())
                .orElse(null);
    }

    /**
     * Finds or creates a label from GraphQL data (title, color).
     * <p>
     * Public because sync services need to resolve labels from GraphQL response data.
     * Uses deterministic composite IDs based on (repositoryId, labelName) rather than
     * GitLab global IDs. GitLab group-level labels share the same global ID across all
     * projects, but labels are stored per-repository in the database. Using the GitLab
     * global ID would cause primary key collisions when the same label appears in
     * multiple projects.
     */
    @Nullable
    public Label findOrCreateLabel(@Nullable String title, @Nullable String color, Repository repository) {
        if (title == null || title.isBlank()) {
            return null;
        }

        Optional<Label> existing = labelRepository.findByRepositoryIdAndName(repository.getId(), title);
        if (existing.isPresent()) {
            return existing.get();
        }

        long nativeId = generateDeterministicLabelId(repository.getId(), title);
        Long providerId = repository.getProviderId();

        labelRepository.insertIfAbsent(nativeId, Objects.requireNonNull(providerId), title, color, repository.getId());
        return labelRepository
                .findByRepositoryIdAndName(repository.getId(), title)
                .orElse(null);
    }

    /** Produces a negative deterministic ID from (repositoryId, labelName) to avoid collisions with real label IDs. */
    private Long generateDeterministicLabelId(Long repositoryId, String labelName) {
        return LabelIdUtils.generateDeterministicId(repositoryId, labelName);
    }

    // Relationship Updates

    /**
     * Updates assignees collection from webhook user list.
     */
    protected boolean updateAssignees(
            List<GitLabWebhookUser> assigneeDtos, Set<User> currentAssignees, Long providerId) {
        Set<User> newAssignees = new HashSet<>();
        for (GitLabWebhookUser dto : assigneeDtos) {
            // A null entry names nobody; an erased person is assigned to nothing again (#6188).
            if (dto == null || gitLabUserService.erased(providerId, dto.id())) continue;
            User assignee = findOrCreateUser(dto, providerId);
            if (assignee != null) {
                newAssignees.add(assignee);
            }
        }

        if (!currentAssignees.equals(newAssignees)) {
            currentAssignees.clear();
            currentAssignees.addAll(newAssignees);
            return true;
        }
        return false;
    }

    /**
     * Updates labels collection from webhook label list.
     */
    protected boolean updateLabels(
            @Nullable List<GitLabWebhookLabel> labelDtos, Collection<Label> currentLabels, Repository repository) {
        if (labelDtos == null) {
            return false;
        }

        Set<Label> newLabels = new HashSet<>();
        for (GitLabWebhookLabel dto : labelDtos) {
            Label label = findOrCreateLabel(dto, repository);
            if (label != null) {
                newLabels.add(label);
            }
        }

        if (!new HashSet<>(currentLabels).equals(newLabels)) {
            currentLabels.clear();
            currentLabels.addAll(newLabels);
            return true;
        }
        return false;
    }

    /** Replaces the labels of an item with those a sync read. Null means that the list is unknown, so it stays. */
    protected boolean updateSyncLabels(
            @Nullable List<SyncLabelData> labels, Collection<Label> currentLabels, Repository repository) {
        if (labels == null) return false;
        Set<Label> newLabels = new HashSet<>();
        for (SyncLabelData data : labels) {
            Label label = findOrCreateLabel(data.title(), data.color(), repository);
            if (label != null) newLabels.add(label);
        }
        if (new HashSet<>(currentLabels).equals(newLabels)) return false;
        currentLabels.clear();
        currentLabels.addAll(newLabels);
        return true;
    }

    /** Replaces the assignees of an item with those a sync read. Null means that the list is unknown, so it stays. */
    protected boolean updateSyncAssignees(
            @Nullable List<GitLabUserLookup> assignees, Set<User> currentAssignees, Long providerId) {
        if (assignees == null) return false;
        Set<User> newAssignees = new HashSet<>();
        for (GitLabUserLookup assignee : assignees) {
            // An erased person is assigned to nothing again (#6188).
            if (isErased(assignee, providerId)) continue;
            User user = findOrCreateUser(assignee, providerId);
            if (user != null) newAssignees.add(user);
        }
        if (currentAssignees.equals(newAssignees)) return false;
        currentAssignees.clear();
        currentAssignees.addAll(newAssignees);
        return true;
    }

    // Timestamp Parsing

    /**
     * Parses a GitLab timestamp string to an Instant.
     * <p>
     * Handles both webhook format ({@code "2026-01-31 19:03:35 +0100"}) and
     * GraphQL ISO-8601 format ({@code "2026-01-31T19:03:35Z"}).
     */
    @Nullable
    public static Instant parseGitLabTimestamp(@Nullable String timestamp) {
        if (timestamp == null || timestamp.isBlank()) {
            return null;
        }
        try {
            // Try ISO-8601 first (GraphQL format)
            return OffsetDateTime.parse(timestamp).toInstant();
        } catch (DateTimeParseException e1) {
            try {
                // Try webhook format
                return OffsetDateTime.parse(timestamp, GITLAB_WEBHOOK_TIMESTAMP).toInstant();
            } catch (DateTimeParseException e2) {
                log.warn("Could not parse GitLab timestamp: value={}", timestamp);
                return null;
            }
        }
    }

    // Sanitization

    /** Strips null bytes and other characters that are invalid in PostgreSQL text columns. */
    @Nullable
    protected String sanitize(@Nullable String input) {
        return PostgresStringUtils.sanitize(input);
    }
}
