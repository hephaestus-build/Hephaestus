package de.tum.cit.aet.hephaestus.core.settings;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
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
    private final InstanceSettingsRepository settings;

    /** The notice of this account, or empty when the instance was never restored or the account is newer. */
    @Transactional(readOnly = true)
    public Optional<RestoreNoticeDTO> read(long accountId) {
        return notice(accountId);
    }

    /**
     * Dismisses the notice of the restore that the person saw, on every device. It does nothing when the restore was
     * another one, so a dismissal never hides a newer restore. A second call changes nothing.
     */
    @Transactional
    public Optional<RestoreNoticeDTO> dismiss(long accountId, Instant restoredAt) {
        settings.dismissRestoreNotice(accountId, restoredAt);
        return notice(accountId);
    }

    private Optional<RestoreNoticeDTO> notice(long accountId) {
        return settings.findRestoreNotice(accountId)
                .map(row -> new RestoreNoticeDTO(
                        row.restoredAt(),
                        row.restorePoint(),
                        row.restoredAt().equals(row.dismissedAt())));
    }
}
