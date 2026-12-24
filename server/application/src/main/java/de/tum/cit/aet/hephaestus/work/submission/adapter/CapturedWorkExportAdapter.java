package de.tum.cit.aet.hephaestus.work.submission.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountCapturedWorkExport;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CapturedWorkExportAdapter implements AccountCapturedWorkExport {
    private final JdbcTemplate jdbc;

    // ExportGenerationWorker binds the owner and holds the source fence before this read.
    @Override
    public List<Version> versions(long accountId) {
        return jdbc.query(
                """
                SELECT s.slug, v.id, w.kind, v.title, v.extent, v.captured_at, v.expires_at, v.content
                FROM captured_version v
                JOIN captured_work w ON w.id = v.work_id AND w.workspace_id = v.workspace_id
                JOIN workspace s ON s.id = v.workspace_id
                WHERE v.account_id = ? AND v.expires_at > clock_timestamp()
                ORDER BY v.captured_at, v.id
                """,
                (row, number) -> new Version(
                        row.getString("slug"),
                        row.getObject("id", UUID.class),
                        row.getString("kind"),
                        row.getString("title"),
                        row.getString("extent"),
                        row.getTimestamp("captured_at").toInstant(),
                        row.getTimestamp("expires_at").toInstant(),
                        row.getBytes("content")),
                accountId);
    }
}
