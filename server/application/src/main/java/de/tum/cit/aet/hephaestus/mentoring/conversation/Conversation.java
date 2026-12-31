package de.tum.cit.aet.hephaestus.mentoring.conversation;

import de.tum.cit.aet.hephaestus.platform.persistence.TimeOrderedIds;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.DynamicUpdate;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.Persistable;

/**
 * One Hephaestus conversation. The main conversation is the developer's single conversation in a workspace: the Slack
 * DM top level and the app timeline. A thread is a conversation of its own that forks the main conversation at one
 * top-level entry, so it runs its own turns in parallel with the main conversation.
 *
 * <p>The developer is an account: one per person (ADR 0056). The partial unique index
 * {@code ux_conversation_main} allows one main conversation per {@code (workspace_id, account_id)};
 * {@code parent_entry_id} is unique, so a parent entry has at most one thread. The Slack identity triple is set on the
 * main conversation only, all or none ({@code chk_conversation_slack}). Entries and turns refer to their conversation
 * by {@code (id, workspace_id, account_id)} ({@code uk_conversation_owner}), so they keep its workspace and account,
 * also when the account changes. Every other foreign key to a conversation uses {@code (id, workspace_id)}, so a row
 * of one workspace never points into another.
 */
@Entity
@Table(
        name = "conversation",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_conversation_parent_entry",
                    columnNames = {"parent_entry_id"}),
            @UniqueConstraint(
                    name = "uk_conversation_tenant",
                    columnNames = {"id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uk_conversation_owner",
                    columnNames = {"id", "workspace_id", "account_id"}),
        },
        indexes = {
            @Index(name = "idx_conversation_workspace_account", columnList = "workspace_id, account_id"),
            @Index(name = "idx_conversation_parent", columnList = "parent_conversation_id"),
        })
@DynamicUpdate
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Conversation implements Persistable<UUID> {

    @Id
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private Long workspaceId;

    /** The developer's account. A thread carries its main conversation's account. */
    @Column(name = "account_id", nullable = false)
    private Long accountId;

    @Nullable
    @Column(name = "parent_conversation_id")
    private UUID parentConversationId;

    @Nullable
    @Column(name = "parent_entry_id")
    private UUID parentEntryId;

    @Nullable
    @Column(name = "slack_team_id", length = 32)
    private String slackTeamId;

    @Nullable
    @Column(name = "slack_user_id", length = 32)
    private String slackUserId;

    @Nullable
    @Column(name = "slack_channel_id", length = 32)
    private String slackChannelId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "last_activity_at", nullable = false)
    private Instant lastActivityAt;

    /** How far the developer read the conversation, on any device; set on the main conversation only. */
    @Nullable
    @Column(name = "last_read_at")
    private Instant lastReadAt;

    /**
     * When the developer deleted the whole conversation, set on the main conversation only. The app shows no entry of
     * the tree that was erased at or before it ({@code ConversationEntryRepository#CLEARED}).
     */
    @Nullable
    @Column(name = "cleared_through")
    private Instant clearedThrough;

    /** The main conversation's removal generation. Only the removal transaction advances it. */
    @Column(name = "scope_epoch", nullable = false, updatable = false)
    @ColumnDefault("0")
    private long scopeEpoch;

    @Transient
    private boolean fresh;

    private Conversation(
            long workspaceId,
            long accountId,
            @Nullable UUID parentConversationId,
            @Nullable UUID parentEntryId,
            Instant now) {
        this.id = TimeOrderedIds.next();
        this.workspaceId = workspaceId;
        this.accountId = accountId;
        this.parentConversationId = parentConversationId;
        this.parentEntryId = parentEntryId;
        this.createdAt = now;
        this.lastActivityAt = now;
        this.fresh = true;
    }

    static Conversation main(long workspaceId, long accountId, Instant now) {
        return new Conversation(workspaceId, accountId, null, null, now);
    }

    static Conversation thread(Conversation main, UUID parentEntryId, Instant now) {
        return new Conversation(main.getWorkspaceId(), main.getAccountId(), main.getId(), parentEntryId, now);
    }

    public boolean isThread() {
        return parentConversationId != null;
    }

    /** The main conversation of this conversation tree: this one, or the one a thread forks. */
    public UUID rootId() {
        UUID parent = parentConversationId;
        return parent != null ? parent : id;
    }

    void touch(Instant now) {
        if (now.isAfter(lastActivityAt)) {
            lastActivityAt = now;
        }
    }

    void bindSlack(String teamId, String userId, String channelId) {
        if (isThread()) {
            throw new IllegalStateException("A Hephaestus thread inherits the Slack identity of its main conversation");
        }
        this.slackTeamId = teamId;
        this.slackUserId = userId;
        this.slackChannelId = channelId;
    }

    @Override
    public boolean isNew() {
        return fresh;
    }

    @PostLoad
    @PostPersist
    void markStored() {
        fresh = false;
    }
}
