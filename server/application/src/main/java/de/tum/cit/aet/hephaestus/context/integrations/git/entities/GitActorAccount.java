package de.tum.cit.aet.hephaestus.context.integrations.git.entities;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/** A dated link. A HOST row without an account records a negative answer. */
@Entity
@Table(
        schema = "git",
        name = "actor_account",
        indexes = {
            @Index(name = "idx_actor_account_actor", columnList = "actor_id, since"),
            @Index(name = "idx_actor_account_user", columnList = "user_id")
        })
@Getter
@NoArgsConstructor
public class GitActorAccount {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "actor_id", nullable = false)
    private Long actorId;

    @Column(
            name = "server_id",
            nullable = false,
            comment = "Copied from the repository only so both foreign keys require the same server.")
    private Long serverId;

    @Column(name = "user_id")
    private @Nullable Long userId;

    @Column(nullable = false, length = 16)
    private String source;

    @Column(nullable = false)
    private Instant since;

    private @Nullable Instant until;
}
