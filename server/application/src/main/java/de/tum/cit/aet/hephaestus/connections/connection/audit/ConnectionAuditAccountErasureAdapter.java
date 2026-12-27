package de.tum.cit.aet.hephaestus.connections.connection.audit;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Keeps connection lifecycle facts without the erased account's attribution or free text. */
@Component
@RequiredArgsConstructor
public class ConnectionAuditAccountErasureAdapter {
    private final JdbcTemplate jdbc;

    public void eraseAccount(long accountId) {
        jdbc.update(
                "UPDATE connection_audit SET actor_account_id=NULL,actor_ref=NULL,detail=NULL WHERE actor_account_id=?",
                accountId);
    }
}
