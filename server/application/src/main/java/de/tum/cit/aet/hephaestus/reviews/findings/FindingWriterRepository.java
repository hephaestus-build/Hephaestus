package de.tum.cit.aet.hephaestus.reviews.findings;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The people whose words the evidence of a Finding holds, for {@link StoredFindingWriters}. It reads no words. */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class FindingWriterRepository {
    /** The evidence of the Finding itself, and of the answers that it explains. */
    private static final String PEOPLE = """
            FROM reviews.evidence e
            JOIN reviews.evidence_person p ON p.evidence_id=e.id AND p.workspace_id=e.workspace_id
            """;

    private static final String OF_FINDINGS = """
            WHERE e.workspace_id=:workspace AND (e.finding_version_id IN (:versions)
              OR e.check_id IN (SELECT l.check_id FROM reviews.check_finding l
                WHERE l.workspace_id=:workspace AND l.finding_version_id IN (:versions)))
            """;

    private final JdbcClient jdbc;

    List<PersonIdentity> identities(long workspaceId, Collection<UUID> versionIds) {
        return jdbc.sql("SELECT DISTINCT u.server_id,u.provider_user_key,u.provider_team_id " + PEOPLE
                        + "JOIN public.provider_user_view u ON u.id=p.provider_user_id " + OF_FINDINGS)
                .param("workspace", workspaceId)
                .param("versions", versionIds)
                .query((row, _) -> new PersonIdentity(
                        row.getLong("server_id"),
                        row.getString("provider_user_key"),
                        row.getString("provider_team_id")))
                .list();
    }

    Set<Long> accounts(long workspaceId, Collection<UUID> versionIds) {
        return jdbc.sql("SELECT DISTINCT p.account_id " + PEOPLE + OF_FINDINGS + " AND p.account_id IS NOT NULL")
                .param("workspace", workspaceId)
                .param("versions", versionIds)
                .query((row, _) -> row.getLong("account_id"))
                .set();
    }
}
