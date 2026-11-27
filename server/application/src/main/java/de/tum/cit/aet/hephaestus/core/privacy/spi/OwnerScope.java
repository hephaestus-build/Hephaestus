package de.tum.cit.aet.hephaestus.core.privacy.spi;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Binds the owner to the database transaction that will use the person rows. */
@Component
@RequiredArgsConstructor
public class OwnerScope {
    /** Marks a job that owns its stored account, or authorized maintenance that resolves the account it operates on. */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    public @interface StoredOwnerOperation {}

    private final JdbcTemplate jdbc;

    public long fromPrincipal(PersonAct act) {
        long account = act.requireSelf();
        bind(account);
        return account;
    }

    /** The owner comes from the stored job or an admitted maintenance operation. */
    public void ofJob(long account) {
        bind(account);
    }

    /**
     * The owner is a project team of a workspace, from the stored job or an admitted maintenance operation. A team
     * worker never binds an account, so the team's rows open and no member's personal rows do.
     */
    public void ofTeamJob(long workspace, UUID team) {
        requireTransaction();
        String scope =
                jdbc.queryForObject("""
            SELECT CASE WHEN public.current_owner_account() IS NULL AND COALESCE(public.current_owner_workspace(), ?) = ?
                            AND COALESCE(public.current_owner_team(), CAST(? AS uuid)) = CAST(? AS uuid)
                        THEN pg_catalog.set_config('hephaestus.owner_workspace', ?::text, true)
                            || pg_catalog.set_config('hephaestus.owner_team', ?, true) END
            """, String.class, workspace, workspace, team, team, workspace, team.toString());
        if (scope == null) {
            throw new IllegalStateException("Team owner scope could not be set.");
        }
    }

    private static void requireTransaction() {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Owner scope requires a database transaction.");
        }
    }

    private void bind(long account) {
        requireTransaction();
        String scope = jdbc.queryForObject("""
            SELECT CASE WHEN COALESCE(public.current_owner_account(), ?) = ? AND public.current_owner_team() IS NULL
                        THEN pg_catalog.set_config('hephaestus.owner_account', ?::text, true) END
            """, String.class, account, account, account);
        if (scope == null) {
            throw new IllegalStateException("Owner scope could not be set.");
        }
    }
}
