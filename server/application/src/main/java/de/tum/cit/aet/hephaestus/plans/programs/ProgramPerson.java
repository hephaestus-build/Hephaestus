package de.tum.cit.aet.hephaestus.plans.programs;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * A person beside a program. The database deletes the rows of
 * the audience and the contact when the person leaves the workspace.
 */
@Entity
@Table(
        name = "plan_program_person",
        indexes = {
            @Index(name = "idx_plan_program_person_program", columnList = "program_id, workspace_id"),
            @Index(name = "idx_plan_program_person_account", columnList = "account_id, workspace_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ProgramPerson {
    public enum Role {
        /** One of the people whom the program is for, while it is for named people. */
        AUDIENCE,
        /** The one person whom people can ask about the program. */
        CONTACT,
        /** The admin who published the program last. */
        PUBLISHER
    }

    @Embeddable
    record Id(
            @Column(name = "program_id", nullable = false, columnDefinition = "UUID")
            UUID programId,

            @Enumerated(EnumType.STRING) @Column(name = "role", nullable = false, length = 16)
            Role role,

            @Column(name = "account_id", nullable = false) long accountId)
            implements Serializable {}

    @EmbeddedId
    private Id id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
