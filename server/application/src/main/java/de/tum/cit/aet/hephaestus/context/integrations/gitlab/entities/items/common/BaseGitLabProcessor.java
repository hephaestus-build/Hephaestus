package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.common.PostgresStringUtils;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.dto.GitLabWebhookUser;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoField;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** What the writers of issues, merge requests and notes share: who a person is, and how GitLab writes a time. */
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
    protected final ProviderUserRepository userRepository;

    protected BaseGitLabProcessor(GitLabUserService gitLabUserService, ProviderUserRepository userRepository) {
        this.gitLabUserService = gitLabUserService;
        this.userRepository = userRepository;
    }

    // User Resolution

    /**
     * Finds or creates a user from webhook data.
     * <p>
     * Delegates to {@link GitLabUserService#findOrCreateUser(GitLabWebhookUser, Long)}.
     */
    @Nullable
    protected ProviderUser findOrCreateUser(@Nullable GitLabWebhookUser dto, Long serverId) {
        return gitLabUserService.findOrCreateUser(dto, serverId);
    }

    /**
     * Finds or creates a user from GraphQL data wrapped in a {@link GitLabUserLookup}.
     * <p>
     * Callers with access to the {@code GitLabUserFields} GraphQL fragment should populate
     * {@link GitLabUserLookup#publicEmail()} so downstream commit-author resolution can
     * match the user by email.
     */
    @Nullable
    public ProviderUser findOrCreateUser(GitLabUserLookup lookup, Long serverId) {
        return gitLabUserService.findOrCreateUser(lookup, serverId);
    }

    /** As {@link #findOrCreateUser(GitLabUserLookup, Long)}, for the author of an item (#6208). */
    @Nullable
    public ProviderUser findOrCreateAuthor(GitLabUserLookup lookup, Long serverId) {
        ProviderUser user = findOrCreateUser(lookup, serverId);
        return user != null ? user : gitLabUserService.erasedAuthor(GitLabUserService.userId(lookup), serverId);
    }

    /**
     * The author that a webhook names by native ID, for an item, a note, or a note's parent. The envelope {@code user}
     * is who acted, which for an edit is the editor, so it is the author only when the IDs match. The route admission
     * fetches every named author's profile, so the author is stored as GitLab reports them, else the stored user with
     * that ID. No author ID names nobody: the actor never stands in (#6206). An erased author is their empty row, also
     * when GitLab no longer reports them (#6208).
     */
    @Nullable
    protected ProviderUser findAuthor(@Nullable Long authorId, @Nullable GitLabWebhookUser actor, Long serverId) {
        if (authorId == null) {
            return null;
        }
        ProviderUser author = actor != null && authorId.equals(actor.id())
                ? findOrCreateUser(actor, serverId)
                : reportedOrStored(authorId, serverId);
        return author != null ? author : gitLabUserService.erasedAuthor(authorId, serverId);
    }

    private @Nullable ProviderUser reportedOrStored(Long authorId, Long serverId) {
        ProviderUser reported = gitLabUserService.findOrCreateReportedUser(authorId, serverId);
        return reported != null
                ? reported
                : userRepository.findByNativeIdAndServerId(authorId, serverId).orElse(null);
    }

    /**
     * Whether GitLab names an erased person as a note's author. Their new note is stored on no path, as a refresh links
     * an erased person to nothing again (#6188). Their stored note keeps no author and no words, as their erasure leaves
     * it. The caller counts the note as handled.
     */
    public boolean skipsNoteOfErasedAuthor(@Nullable Long authorId, Long serverId) {
        return skipped(gitLabUserService.erased(serverId, authorId));
    }

    /** {@link #skipsNoteOfErasedAuthor(Long, Long)} for a note that a sync reads. */
    public boolean skipsNoteOfErasedAuthor(@Nullable GitLabUserLookup author, Long serverId) {
        return skipped(author != null && gitLabUserService.isErased(author, serverId));
    }

    /**
     * Whether GitLab's author of a stored note replaces the stored one. GitLab knows who wrote a note, so its author
     * corrects a stored author that differs, such as an editor that an earlier release stored. A caller with no resolved
     * author keeps the stored one (#6206).
     */
    public static boolean replacesAuthor(ProviderUser author, @Nullable ProviderUser stored) {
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
    public boolean erased(Long serverId, @Nullable Long nativeId) {
        return gitLabUserService.erased(serverId, nativeId);
    }

    /** Whether a listed user is an erased person, whom an item refresh links to nothing again (#6188). */
    public boolean isErased(GitLabUserLookup lookup, Long serverId) {
        return gitLabUserService.isErased(lookup, serverId);
    }

    // Relationship Updates

    /**
     * Updates assignees collection from webhook user list.
     */
    protected boolean updateAssignees(
            List<GitLabWebhookUser> assigneeDtos, Set<ProviderUser> currentAssignees, Long serverId) {
        Set<ProviderUser> newAssignees = new HashSet<>();
        for (GitLabWebhookUser dto : assigneeDtos) {
            // A null entry names nobody; an erased person is assigned to nothing again (#6188).
            if (dto == null || gitLabUserService.erased(serverId, dto.id())) continue;
            ProviderUser assignee = findOrCreateUser(dto, serverId);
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

    /** Replaces the assignees of an item with those a sync read. Null means that the list is unknown, so it stays. */
    protected boolean updateSyncAssignees(
            @Nullable List<GitLabUserLookup> assignees, Set<ProviderUser> currentAssignees, Long serverId) {
        if (assignees == null) return false;
        Set<ProviderUser> newAssignees = new HashSet<>();
        for (GitLabUserLookup assignee : assignees) {
            // An erased person is assigned to nothing again (#6188).
            if (isErased(assignee, serverId)) continue;
            ProviderUser user = findOrCreateUser(assignee, serverId);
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
                log.warn("Could not parse GitLab timestamp: length={}", timestamp.length());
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
