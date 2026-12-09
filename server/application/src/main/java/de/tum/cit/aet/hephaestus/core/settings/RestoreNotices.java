package de.tum.cit.aet.hephaestus.core.settings;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The notice that a database restore leaves for each person who existed before it (ADR 0140 decision 8). The erasure
 * recovery writes {@code instance_settings.restored_at}. An account that was created after that time has lost nothing
 * to the restore, so it has no notice.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class RestoreNotices {
    private final NamedParameterJdbcTemplate jdbc;

    /** The notice of this account, or empty when the instance was never restored or the account is newer. */
    @Transactional(readOnly = true)
    public Optional<RestoreNoticeDTO> read(long accountId) {
        List<RestoreNoticeDTO> notices = jdbc.query("""
                SELECT s.restored_at, s.restore_point, a.restore_notice_dismissed_at
                FROM instance_settings s, account a
                WHERE s.id = 1 AND a.id = :account
                  AND s.restored_at IS NOT NULL AND a.created_at <= s.restored_at
                """, new MapSqlParameterSource("account", accountId), (row, number) -> {
            Instant restoredAt = row.getTimestamp("restored_at").toInstant();
            Timestamp dismissed = row.getTimestamp("restore_notice_dismissed_at");
            return new RestoreNoticeDTO(
                    restoredAt,
                    row.getTimestamp("restore_point").toInstant(),
                    dismissed != null && dismissed.toInstant().equals(restoredAt));
        });
        return notices.stream().findFirst();
    }

    /**
     * Dismisses the notice of the restore that the person saw, on every device. It does nothing when the restore was
     * another one, so a dismissal never hides a newer restore. A second call changes nothing.
     */
    @Transactional
    public Optional<RestoreNoticeDTO> dismiss(long accountId, Instant restoredAt) {
        jdbc.update("""
                UPDATE account SET restore_notice_dismissed_at = :restoredAt
                WHERE id = :account AND :restoredAt = (SELECT restored_at FROM instance_settings WHERE id = 1)
                """, new MapSqlParameterSource("account", accountId).addValue("restoredAt", Timestamp.from(restoredAt)));
        return read(accountId);
    }
}
