package de.tum.cit.aet.hephaestus.accounts.signin.jwt;

import de.tum.cit.aet.hephaestus.platform.persistence.MigrationSecrets;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import java.util.Objects;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.context.annotation.Role;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Repository;

/** Migration can run before the sign-in service and its repositories exist. */
@NamedInterface("migration-secrets")
@Repository
@Role(BeanDefinition.ROLE_INFRASTRUCTURE)
@ConditionalOnBooleanProperty(name = "spring.liquibase.enabled", matchIfMissing = true)
public class SigningKeyCheck implements MigrationSecrets {
    @Override
    public void verify(JdbcClient jdbc, SystemSecrets secrets) {
        jdbc.sql("SELECT kid, private_key_pem FROM public.jwt_signing_key WHERE active")
                .query(rs -> {
                    secrets.open(
                            Objects.requireNonNull(rs.getBytes(2)),
                            JwtSigningKey.secretBinding(Objects.requireNonNull(rs.getString(1))));
                });
    }
}
