package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
class PersonalSpaceErasureScope {
    private final OwnerBindings bindings;
    private final OwnerScope owners;

    /**
     * The caller holds the account and personal space locks. A direct purge can arrive without a bound person.
     * It must still name the account under erasure that owns this space. Restore the person after the purge.
     */
    void inErasedPersonalSpace(long account, long space, Runnable erasure) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Owner scope requires a database transaction.");
        }
        var person = bindings.currentOwner(account, space);
        if (!person.own()) throw new IllegalStateException("The workspace is not the personal space of this person.");
        bindings.bindPerson("", "");
        owners.inWorkspaceJob(space, erasure);
        bindings.bindPerson(person.person(), person.slackUsers());
    }

    private record BoundPerson(String person, String slackUsers, boolean own) {}

    @Repository
    @RequiredArgsConstructor
    private static class OwnerBindings {
        private final JdbcClient jdbc;

        BoundPerson currentOwner(long account, long space) {
            return jdbc.sql("""
                    SELECT p.person, p.slack_users, public.current_owner_board() IS NULL AND EXISTS (
                        SELECT 1 FROM public.workspace w JOIN public.account_view a ON a.account_id = w.personal_account_id
                        WHERE w.id = ? AND a.account_id = ? AND a.status IN ('DELETING', 'DELETED')
                          AND (a.account_id = public.current_owner_account() OR
                              (p.person = '' AND NULLIF(pg_catalog.current_setting('hephaestus.owner_account', true), '') IS NULL))
                    ) AS own
                    FROM (SELECT COALESCE(pg_catalog.current_setting('hephaestus.owner_person', true), '') AS person,
                                 COALESCE(pg_catalog.current_setting('hephaestus.owner_slack_users', true), '') AS slack_users) p
                    """)
                    .param(space)
                    .param(account)
                    .query((row, index) -> new BoundPerson(
                            row.getString("person"), row.getString("slack_users"), row.getBoolean("own")))
                    .single();
        }

        void bindPerson(String person, String slackUsers) {
            jdbc.sql("SELECT pg_catalog.set_config('hephaestus.owner_person', ?, true)"
                            + " || pg_catalog.set_config('hephaestus.owner_slack_users', ?, true)")
                    .param(person)
                    .param(slackUsers)
                    .query(String.class)
                    .single();
        }
    }
}
