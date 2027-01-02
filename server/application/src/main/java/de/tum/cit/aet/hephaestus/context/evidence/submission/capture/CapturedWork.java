package de.tum.cit.aet.hephaestus.context.evidence.submission.capture;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * A board that members sent for a review. The random key that the editor keeps on the board names it. It holds no person:
 * each version belongs to the member who sent it.
 */
@Entity
@Table(
        name = "captured_work",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_captured_work_source",
                    columnNames = {"workspace_id", "kind", "source_key"}),
            @UniqueConstraint(
                    name = "uk_captured_work_workspace",
                    columnNames = {"id", "workspace_id"})
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CapturedWork {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false)
    private Long id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "kind", nullable = false, length = 64)
    private String kind;

    @Column(name = "source_key", nullable = false)
    private UUID sourceKey;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
