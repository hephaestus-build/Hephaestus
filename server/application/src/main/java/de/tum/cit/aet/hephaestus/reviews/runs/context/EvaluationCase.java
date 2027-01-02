package de.tum.cit.aet.hephaestus.reviews.runs.context;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonOwned;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.RawCheckAccess;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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
@RawCheckAccess
@Getter
@Table(
        name = "evaluation_case",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_evaluation_case_owner",
                    columnNames = {"id", "workspace_id", "account_id"}),
            @UniqueConstraint(
                    name = "uk_evaluation_case_workspace",
                    columnNames = {"id", "workspace_id"}),
        },
        indexes = {
            @Index(name = "idx_evaluation_case_list", columnList = "account_id,workspace_id,captured_at,id"),
            @Index(name = "idx_evaluation_case_item", columnList = "workspace_id,item_id")
        })
public class EvaluationCase {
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

    @Column(name = "captured_at", nullable = false)
    private Instant capturedAt;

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
}
