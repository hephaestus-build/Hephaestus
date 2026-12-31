package de.tum.cit.aet.hephaestus.reviews.context;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonOwned;
import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

@Entity
@PersonOwned
@RawObservationAccess
@Getter
@Table(
        name = "calibration_capture",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_calibration_capture_owner",
                    columnNames = {"id", "workspace_id", "account_id"}),
            @UniqueConstraint(
                    name = "uk_calibration_capture_workspace",
                    columnNames = {"id", "workspace_id"}),
        },
        indexes = {
            @Index(name = "idx_calibration_capture_list", columnList = "account_id,workspace_id,captured_at,id"),
            @Index(name = "idx_calibration_capture_item", columnList = "workspace_id,item_id"),
            @Index(name = "idx_calibration_capture_expiry", columnList = "expires_at")
        })
public class CalibrationCapture {
    @Id
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "account_id", nullable = false)
    private long accountId;

    @Column(name = "item_id", nullable = false)
    private long itemId;

    @Column(name = "item_version", nullable = false, length = 1024)
    private String itemVersion;

    @Column(nullable = false, length = 64)
    private String digest;

    @Column(name = "captured_at", nullable = false)
    private Instant capturedAt;

    @Column(name = "expires_at", nullable = false)
    private Instant expiresAt;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private JsonNode dependencies;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "runtime_case", columnDefinition = "jsonb")
    private @Nullable JsonNode runtimeCase;

    /** The owner's own words. No test reads them. */
    @Column(length = 4000)
    private @Nullable String note;

    @Column(name = "note_edited_at")
    private @Nullable Instant noteEditedAt;

    @Enumerated(EnumType.STRING)
    @Column(name = "expected_outcome", length = 32)
    private @Nullable ResultOutcome expectedOutcome;

    @Column(name = "expected_at")
    private @Nullable Instant expectedAt;
}
