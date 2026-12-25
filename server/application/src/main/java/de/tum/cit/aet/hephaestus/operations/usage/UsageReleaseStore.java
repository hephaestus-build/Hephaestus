package de.tum.cit.aet.hephaestus.operations.usage;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

@WorkspaceAgnostic("usage_release is global: one row per period for the whole instance")
interface UsageReleaseStore extends Repository<UsageRelease, LocalDate> {

    /** One stored release as a reader needs it. */
    record ReleasedRow(LocalDate periodStart, Instant computedAt, short schemaVersion, String figures) {}

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.operations.usage.UsageReleaseStore$ReleasedRow(
                u.periodStart, u.computedAt, u.schemaVersion, u.figures)
            FROM UsageRelease u
            ORDER BY u.periodStart DESC
            """)
    List<ReleasedRow> findReleased();

    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.operations.usage.UsageReleaseStore$ReleasedRow(
                u.periodStart, u.computedAt, u.schemaVersion, u.figures)
            FROM UsageRelease u
            WHERE u.periodStart = :start
            """)
    Optional<ReleasedRow> findReleased(@Param("start") LocalDate start);

    @Query("SELECT count(u) > 0 FROM UsageRelease u WHERE u.periodStart = :start")
    boolean isReleased(@Param("start") LocalDate start);

    @Query("SELECT max(u.periodStart) FROM UsageRelease u")
    Optional<LocalDate> findLatestPeriodStart();

    /**
     * Releases one period once. A second release of the same period, from this or another replica, changes nothing, and
     * the database refuses any update or delete of a released row.
     */
    @Modifying
    @NativeQuery("""
            INSERT INTO usage_release (period_start, period_end, computed_at, schema_version, figures)
            VALUES (:start, :end, :computedAt, :version, CAST(:figures AS jsonb))
            ON CONFLICT (period_start) DO NOTHING
            """)
    int insertOnce(
            @Param("start") LocalDate start,
            @Param("end") LocalDate end,
            @Param("computedAt") Instant computedAt,
            @Param("version") short version,
            @Param("figures") String figures);
}
