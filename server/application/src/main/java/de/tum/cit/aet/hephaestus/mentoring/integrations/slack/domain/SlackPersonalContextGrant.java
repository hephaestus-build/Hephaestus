package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * An account owner's record of the grant of ADR 0161 for one Slack binding: whose personal context its direct messages
 * may use, under which retention and export terms. Granting and revoking each give the record a new generation, drawn
 * from the identity sequence, so no generation repeats until a restore rewinds it; recovery then revokes every grant.
 */
@Entity
@Table(
        name = "personal_context_grant",
        schema = "slack",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_slack_personal_context_grant_binding",
                        columnNames = {"account_id", "connection_id"}),
        indexes = {
            @Index(name = "idx_slack_personal_context_grant_workspace", columnList = "workspace_id, account_id"),
            @Index(name = "idx_slack_personal_context_grant_connection", columnList = "connection_id, workspace_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SlackPersonalContextGrant {
    /**
     * The retention and export terms that the app shows. Raise it only in a release whose webapp ships the new copy and
     * the matching constant; the webapp sends its own constant with a grant. A grant under earlier terms is not active.
     */
    public static final int TERMS_VERSION = 1;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private @Nullable Long id;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private Long workspaceId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private Long accountId;

    @Column(name = "connection_id", nullable = false, updatable = false)
    private Long connectionId;

    @Column(name = "team_id", nullable = false, length = 64)
    private String teamId;

    @Column(name = "slack_user_id", nullable = false, length = 64)
    private String slackUserId;

    @Column(name = "generation", nullable = false)
    private long generation;

    @Column(name = "terms_version", nullable = false)
    private int termsVersion;

    @Column(name = "granted_at", nullable = false)
    private Instant grantedAt;

    @Column(name = "revoked_at")
    private @Nullable Instant revokedAt;
}
