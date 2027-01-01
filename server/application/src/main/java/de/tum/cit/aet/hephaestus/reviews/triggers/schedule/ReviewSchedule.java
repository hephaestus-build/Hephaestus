package de.tum.cit.aet.hephaestus.reviews.triggers.schedule;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ReviewCadence;
import de.tum.cit.aet.hephaestus.reviews.review.AgreedMoment;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.ConstraintMode;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.ForeignKey;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Builder.Default;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

@Entity
@Table(
        name = "review_schedule",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_review_schedule_workspace_id",
                    columnNames = {"id", "workspace_id"}),
            @UniqueConstraint(
                    name = "uk_review_schedule_workspace_kind",
                    columnNames = {"workspace_id", "kind"})
        })
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ReviewSchedule {

    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Default
    @Version
    @ColumnDefault("0")
    @Column(name = "version", nullable = false)
    private long version = 0L;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "kind", nullable = false, length = 64)
    private String kind;

    @Default
    @Enumerated(EnumType.STRING)
    @ColumnDefault("'DAILY'")
    @Column(name = "cadence", nullable = false, length = 16)
    private ReviewCadence cadence = ReviewCadence.DAILY;

    @Column(name = "lookback_days", nullable = false)
    private int lookbackDays;

    @Default
    @ColumnDefault("true")
    @Column(name = "enabled", nullable = false)
    private boolean enabled = true;

    @OneToOne(fetch = FetchType.LAZY, cascade = CascadeType.ALL, optional = false, orphanRemoval = true)
    // The baseline enforces the workspace and the moment together with fk_review_schedule_moment.
    @JoinColumn(name = "moment_id", nullable = false, foreignKey = @ForeignKey(ConstraintMode.NO_CONSTRAINT))
    private AgreedMoment moment;

    public Instant getNextRunAt() {
        return moment.getDueAt();
    }

    public void setNextRunAt(Instant due) {
        String cause = "schedule:" + id;
        if (moment == null) moment = new AgreedMoment(workspaceId, null, "review", cause, due);
        else moment.move(cause, due);
    }

    @Column(name = "last_run_at")
    private @Nullable Instant lastRunAt;

    @Column(name = "created_by_account_id")
    private @Nullable Long createdByAccountId;

    @ColumnDefault("CURRENT_TIMESTAMP")
    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @ColumnDefault("CURRENT_TIMESTAMP")
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;
}
