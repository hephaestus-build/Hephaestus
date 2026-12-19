package de.tum.cit.aet.hephaestus.reviews.practices.growth;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.time.LocalDate;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * One outcome for one person, one canonical piece of work and one portable practice (ADR 0130 decision 6). The row
 * belongs to one workspace: the team workspace of the reviewed work, or the person's personal space for an import. The
 * dedupe key spans workspaces, so a change mirrored in two workspaces has one point. The practice is its portable
 * identity, not a key, because the point outlives the practice row. A deleted point stays as its own tombstone for the
 * learning bundle, without its outcome and week. Nothing writes it yet.
 */
@Entity
@Table(
        name = "growth_point",
        uniqueConstraints = {
            @UniqueConstraint(
                    name = "uk_growth_point_portable",
                    columnNames = {"portable_id"}),
            @UniqueConstraint(
                    name = "uk_growth_point_work",
                    columnNames = {"account_id", "canonical_item_key", "identity_key"}),
            @UniqueConstraint(
                    name = "uk_growth_point_origin",
                    columnNames = {"account_id", "origin_instance_id", "origin_portable_id"})
        },
        indexes = {
            @Index(name = "idx_growth_point_workspace", columnList = "workspace_id, account_id"),
            @Index(name = "idx_growth_point_work_ref", columnList = "work_ref, workspace_id")
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GrowthPoint {

    @Id
    @Column(name = "id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID id;

    /** The id that the learning bundle carries. It never changes, also when the point moves to another workspace. */
    @Column(name = "portable_id", nullable = false, updatable = false, columnDefinition = "UUID")
    private UUID portableId;

    /** Rises with every change that the learning bundle carries, so a restore outranks the tombstone before it. */
    @Column(name = "revision", nullable = false)
    private long revision;

    @Column(name = "workspace_id", nullable = false, updatable = false)
    private long workspaceId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private long accountId;

    @Enumerated(EnumType.STRING)
    @Column(name = "made_by", nullable = false, updatable = false, length = 16)
    private GrowthPointMadeBy madeBy;

    /** The portable practice identity, {@code <domain>/<slug>}. A local practice has none and makes no point. */
    @Column(name = "identity_key", nullable = false, updatable = false, length = 160)
    private String identityKey;

    @Column(name = "comparability_class", length = 96)
    private @Nullable String comparabilityClass;

    /** The SHA-256 of the work's canonical address, for a review point. It never leaves the instance. */
    @Column(name = "canonical_item_key", updatable = false, length = 64)
    private @Nullable String canonicalItemKey;

    /** The reviewed item, of this workspace. It becomes null when the item goes, and the point stays. */
    @Column(name = "work_ref")
    private @Nullable Long workRef;

    @Enumerated(EnumType.STRING)
    @Column(name = "outcome", length = 16)
    private @Nullable GrowthPointOutcome outcome;

    /** The Monday of the ISO week of the outcome. */
    @Column(name = "occurred_week")
    private @Nullable LocalDate occurredWeek;

    @Enumerated(EnumType.STRING)
    @Column(name = "state", nullable = false, length = 16)
    private GrowthPointState state;

    /** The issuing instance of an imported point, which every later bundle copies unchanged. */
    @Column(name = "origin_instance_id", updatable = false, columnDefinition = "UUID")
    private @Nullable UUID originInstanceId;

    @Column(name = "origin_portable_id", updatable = false, columnDefinition = "UUID")
    private @Nullable UUID originPortableId;
}
