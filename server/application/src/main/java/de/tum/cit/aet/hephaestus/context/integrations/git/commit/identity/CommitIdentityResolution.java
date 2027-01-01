package de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.jspecify.annotations.Nullable;

/**
 * One email on one repository whose commit links wait for the provider's answer.
 *
 * <p>The question points at the actor and a representative commit. It holds no email. Erasing the actor removes the question.
 */
@Entity
@Table(
        schema = "git",
        name = "account_question",
        indexes = {
            @Index(name = "idx_account_question_queue", columnList = "state, attempts, id"),
            @Index(name = "idx_account_question_repository", columnList = "repository_id"),
            @Index(name = "idx_account_question_commit", columnList = "commit_id, repository_id")
        })
@Getter
@Setter
@NoArgsConstructor
public class CommitIdentityResolution {

    public enum State {
        PENDING,
        RESOLVED,
        NO_ACCOUNT,
        UNANSWERED
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "repository_id", nullable = false)
    private Long repositoryId;

    @Column(name = "commit_id", nullable = false)
    private Long commitId;

    @Column(name = "actor_id", nullable = false)
    private Long actorId;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 16)
    private State state = State.PENDING;

    @Column(name = "attempts", nullable = false)
    private int attempts;

    @Column(name = "finished_at")
    private @Nullable Instant finishedAt;

    /** A deferred email waits while the credential that received the deadline is still active. */
    @Column(name = "deferred_connection_id")
    private @Nullable Long deferredConnectionId;

    @Column(name = "deferred_credentials_generation")
    private @Nullable Long deferredCredentialsGeneration;

    @Column(name = "deferred_until")
    private @Nullable Instant deferredUntil;
}
