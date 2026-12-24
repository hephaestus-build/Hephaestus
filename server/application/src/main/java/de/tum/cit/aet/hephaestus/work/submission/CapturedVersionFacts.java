package de.tum.cit.aet.hephaestus.work.submission;

import java.util.Collection;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;

/**
 * Which captured work a workspace holds, whose it is and whether each version is available. The database function
 * {@code captured_version_facts} answers without one bound owner, and it never returns a title or content.
 */
@Component
@RequiredArgsConstructor
public class CapturedVersionFacts {
    private final JdbcTemplate jdbc;

    /** The row lock on each version that the read finds; a lock lasts until the caller's transaction ends. */
    public enum Lock {
        NONE,
        SHARE,
        UPDATE
    }

    public record Fact(long workId, String kind, long accountId, UUID versionId, int sequence, boolean available) {}

    public List<Fact> ofWorks(long workspaceId, Collection<Long> workIds) {
        return workIds.isEmpty() ? List.of() : read(workspaceId, workIds, null, Lock.NONE);
    }

    public List<Fact> ofVersions(long workspaceId, Collection<UUID> versionIds, Lock lock) {
        return versionIds.isEmpty() ? List.of() : read(workspaceId, null, versionIds, lock);
    }

    /** Locks every captured version of the workspace for update, in id order. */
    public void lockWorkspace(long workspaceId) {
        read(workspaceId, null, null, Lock.UPDATE);
    }

    private List<Fact> read(
            long workspaceId, @Nullable Collection<Long> works, @Nullable Collection<UUID> versions, Lock lock) {
        return jdbc.query(
                "SELECT * FROM public.captured_version_facts(?, CAST(? AS bigint[]), CAST(? AS uuid[]), ?)",
                (row, number) -> new Fact(
                        row.getLong("work_id"),
                        row.getString("kind"),
                        row.getLong("account_id"),
                        row.getObject("version_id", UUID.class),
                        row.getInt("sequence_number"),
                        row.getBoolean("available")),
                workspaceId,
                array("bigint", works),
                array("uuid", versions),
                lock.name());
    }

    private static @Nullable SqlArrayValue array(String type, @Nullable Collection<?> values) {
        return values == null
                ? null
                : new SqlArrayValue(type, values.stream().distinct().toArray());
    }
}
