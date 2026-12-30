package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Binds one owner to the database transaction that will use the rows. */
@Component
@RequiredArgsConstructor
public class OwnerScope {
    /** Marks a job with a stored owner or authorized maintenance that resolves the owner it operates on. */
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

    /** Binds only the workspace of an admitted operation. A board requires its own transaction. */
    public void ofWorkspaceJob(long workspace) {
        requireTransaction();
        bindWorkspace(workspace);
    }

    private void bindWorkspace(long workspace) {
        String scope = jdbc.queryForObject("""
            SELECT CASE WHEN public.current_owner_account() IS NULL AND public.current_owner_board() IS NULL
                            AND COALESCE(public.current_owner_workspace(), ?) = ?
                        THEN pg_catalog.set_config('hephaestus.owner_workspace', ?::text, true) END
            """, String.class, workspace, workspace, workspace);
        if (scope == null) {
            throw new IllegalStateException("Workspace owner scope could not be set.");
        }
    }

    /**
     * Binds the workspace, or keeps the binding of a transaction that already carries it. The narrower binding of a
     * board stays: the step never switches the owner.
     */
    public void keepWorkspaceJob(long workspace) {
        requireTransaction();
        Long bound = jdbc.queryForObject("SELECT public.current_owner_workspace()", Long.class);
        if (bound == null || bound != workspace) bindWorkspace(workspace);
    }

    /**
     * Runs one step of a maintenance transaction that spans workspaces, such as the removal of an item that two of them
     * import. The step keeps the locks and the rollback of its transaction: a second transaction would wait for them.
     * Write the pending changes of the entities before the step and at its end, because each write needs its own owner.
     * An account or a board never changes its workspace.
     */
    public void inWorkspaceJob(long workspace, Runnable step) {
        requireTransaction();
        Long previous = jdbc.queryForObject("SELECT public.current_owner_workspace()", Long.class);
        if (previous != null && previous == workspace) {
            step.run();
            return;
        }
        String scope = jdbc.queryForObject("""
            SELECT CASE WHEN public.current_owner_account() IS NULL AND public.current_owner_board() IS NULL
                        THEN pg_catalog.set_config('hephaestus.owner_workspace', ?::text, true) END
            """, String.class, workspace);
        if (scope == null) {
            throw new IllegalStateException("Workspace owner scope could not be set.");
        }
        step.run();
        // A failed step rolls the transaction back, and the setting with it.
        jdbc.queryForObject(
                "SELECT pg_catalog.set_config('hephaestus.owner_workspace', ?, true)",
                String.class,
                previous == null ? "" : previous.toString());
    }

    /**
     * The owner is a board of a workspace, from the stored job or an admitted maintenance operation. A board worker
     * never binds an account, so the board's rows open and no person's rows do.
     */
    public void ofBoardJob(long workspace, long board) {
        requireTransaction();
        String scope = jdbc.queryForObject("""
            SELECT CASE WHEN public.current_owner_account() IS NULL
                            AND COALESCE(public.current_owner_workspace(), ?) = ?
                            AND (public.current_owner_workspace() IS NULL OR public.current_owner_board() IS NOT NULL)
                            AND COALESCE(public.current_owner_board(), ?) = ?
                        THEN pg_catalog.set_config('hephaestus.owner_workspace', ?::text, true)
                            || pg_catalog.set_config('hephaestus.owner_board', ?::text, true) END
            """, String.class, workspace, workspace, board, board, workspace, board);
        if (scope == null) {
            throw new IllegalStateException("Board owner scope could not be set.");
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
            SELECT CASE WHEN COALESCE(public.current_owner_account(), ?) = ? AND public.current_owner_board() IS NULL
                            AND public.current_owner_workspace() IS NULL
                        THEN pg_catalog.set_config('hephaestus.owner_account', ?::text, true) END
            """, String.class, account, account, account);
        if (scope == null) {
            throw new IllegalStateException("Owner scope could not be set.");
        }
    }
}
