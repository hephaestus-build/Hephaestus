package de.tum.cit.aet.hephaestus.platform.persistence;

import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Check that the system key opens existing values on the session that holds the migration lock. */
public interface MigrationSecrets {
    void verify(JdbcClient jdbc, SystemSecrets secrets);
}
