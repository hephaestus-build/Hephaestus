package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService.CopyHandler;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService.ListedCopy;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The remaining receipts for copies that an earlier release tried to remove. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PersonDataExternalRemovals {
    private final JdbcTemplate jdbc;

    @Transactional(readOnly = true)
    public List<ListedCopy> listed(UUID request) {
        var copies = new ArrayList<ListedCopy>();
        jdbc.query(
                "SELECT workspace_id,locator,outcome,resolved_at IS NOT NULL"
                        + " FROM person_data_external_removal WHERE request_id=? ORDER BY created_at,id",
                rs -> {
                    String outcome = rs.getString(3);
                    boolean resolved = rs.getBoolean(4);
                    CopyHandler handler = outcome == null || removed(outcome)
                            ? CopyHandler.HEPHAESTUS
                            : resolved ? CopyHandler.ADMINISTRATOR : CopyHandler.DELETE_FAILED;
                    copies.add(new ListedCopy(rs.getLong(1), Objects.requireNonNull(rs.getString(2)), handler));
                },
                request);
        return copies;
    }

    /** Resolves every copy that Hephaestus could not remove and that the administrator was shown. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void resolve(UUID request) {
        jdbc.update(
                "UPDATE person_data_external_removal SET resolved_at=clock_timestamp() WHERE request_id=?"
                        + " AND resolved_at IS NULL AND outcome IS NOT NULL AND outcome NOT IN ('DELETED','ALREADY_GONE')",
                request);
    }

    /** Drops the record with the request's completion; the receipt keeps no locator. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void forget(UUID request) {
        jdbc.update("DELETE FROM person_data_external_removal WHERE request_id=?", request);
    }

    private static boolean removed(String outcome) {
        return outcome.equals("DELETED") || outcome.equals("ALREADY_GONE");
    }
}
