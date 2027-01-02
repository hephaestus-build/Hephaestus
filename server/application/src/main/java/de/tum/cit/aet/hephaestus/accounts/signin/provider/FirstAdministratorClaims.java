package de.tum.cit.aet.hephaestus.accounts.signin.provider;

import de.tum.cit.aet.hephaestus.accounts.identities.provider.LoginProvider.ProviderType;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Repository;

/** Assignment and sign-in use the same claim in the caller's organization and transaction. */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface("login-providers")
public class FirstAdministratorClaims {
    private final JdbcClient jdbc;

    @NamedInterface("login-providers")
    public record PendingFirstAdminDTO(
            @NonNull ProviderType type, @NonNull String baseUrl) {}

    public void designate(long server, String subject) {
        jdbc.sql("INSERT INTO first_admin(server_id,subject) VALUES (?,?)")
                .params(server, subject)
                .update();
    }

    public Optional<PendingFirstAdminDTO> pendingServer() {
        return jdbc.sql("""
            SELECT p.type,p.base_url FROM first_admin a JOIN login_provider p
              ON p.organization_id=a.organization_id AND p.server_id=a.server_id
             WHERE a.organization_id=current_organization()
            """)
                .query((row, index) -> new PendingFirstAdminDTO(
                        ProviderType.valueOf(Objects.requireNonNull(row.getString("type"))),
                        Objects.requireNonNull(row.getString("base_url"))))
                .optional();
    }

    public int reassign(String subject) {
        return jdbc.sql("UPDATE first_admin SET subject=? WHERE organization_id=current_organization()")
                .param(subject)
                .update();
    }

    public int claim(long server, String subject) {
        return jdbc.sql("""
                DELETE FROM first_admin
                 WHERE organization_id = current_organization() AND server_id = ? AND subject = ?
                """).params(server, subject).update();
    }

    public boolean recordAssignment(long actor, boolean created) {
        jdbc.sql("SELECT set_config('hephaestus.first_admin_actor', ?, true)")
                .param(Long.toString(actor))
                .query(String.class)
                .single();
        return jdbc.sql("SELECT audit_first_admin(?)")
                .param(created)
                .query(Boolean.class)
                .single();
    }
}
