package de.tum.cit.aet.hephaestus.work.integrations.gitlab.project;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/** A project that the workspace stopped on one connection. The stop outlives the stored project. */
@Entity
@Table(schema = "gitlab", name = "stopped_project")
@Getter
@NoArgsConstructor
public class StoppedProject {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private long workspaceId;
    private @Nullable Long connectionId;
    private long providerId;
    private long nativeId;

    /** An explicit inclusion on this connection overrides an unassigned stop. */
    @Column(nullable = false)
    @ColumnDefault("false")
    private boolean included;

    /** Null when the removal of the kept work spent it, or when the stop is older than receipts. */
    private @Nullable UUID receipt;
}
