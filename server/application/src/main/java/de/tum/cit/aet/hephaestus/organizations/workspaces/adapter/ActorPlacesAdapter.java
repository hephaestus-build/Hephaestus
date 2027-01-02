package de.tum.cit.aet.hephaestus.organizations.workspaces.adapter;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ActorPlaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.function.LongConsumer;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@WorkspaceAgnostic("An export and an erasure follow what an instance admin did in each organization")
@Transactional(propagation = Propagation.MANDATORY)
public class ActorPlacesAdapter implements ActorPlaces {
    private final JdbcTemplate jdbc;

    @Override
    public void inOrganizations(LongConsumer visit) {
        var caller = caller();
        var organizations = jdbc.query("""
            SELECT o.id FROM public.organization o
             WHERE o.id = public.current_organization() OR EXISTS (SELECT FROM public.organization home
                    WHERE home.id = public.current_organization() AND home.first_organization)
             ORDER BY o.id
            """, (row, index) -> row.getLong(1));
        for (long organization : organizations) {
            bind(new Binding(Long.toString(organization), "", "", "", ""));
            visit.accept(organization);
        }
        // A failed visit rolls the transaction back, and the settings with it.
        bind(caller);
    }

    @Override
    public void inWorkspaces(WorkspaceVisit visit) {
        inOrganizations(organization -> {
            for (long workspace : boundWorkspaces()) {
                bind(new Binding(Long.toString(organization), Long.toString(workspace), "", "", ""));
                visit.accept(organization, workspace);
            }
        });
    }

    @Override
    public void inOwnWorkspaces(LongConsumer visit) {
        inOwnWorkspaces(boundWorkspaces(), visit);
    }

    @Override
    public void inOwnWorkspaces(Collection<Long> workspaces, LongConsumer visit) {
        var caller = caller();
        for (long workspace : workspaces) {
            bind(new Binding(caller.organization(), Long.toString(workspace), "", "", ""));
            visit.accept(workspace);
        }
        bind(caller);
    }

    @Override
    public void inNoWorkspace(Runnable visit) {
        var caller = caller();
        bind(new Binding(caller.organization(), Long.toString(OrganizationJobs.NO_WORKSPACE), "", "", ""));
        visit.run();
        bind(caller);
    }

    /** The policy of the organization limits the rows. */
    private List<Long> boundWorkspaces() {
        return jdbc.query("SELECT id FROM public.workspace ORDER BY id", (row, index) -> row.getLong(1));
    }

    private Binding caller() {
        return Objects.requireNonNull(jdbc.queryForObject("""
            SELECT public.current_organization()::text, pg_catalog.current_setting('hephaestus.owner_workspace', true),
                   pg_catalog.current_setting('hephaestus.owner_account', true),
                   pg_catalog.current_setting('hephaestus.owner_person', true),
                   pg_catalog.current_setting('hephaestus.owner_slack_users', true),
                   public.current_owner_board() IS NOT NULL
            """, (row, index) -> {
            if (row.getString(1) == null || row.getBoolean(6))
                throw new IllegalStateException("The actions of an account need its organization, and no board.");
            return new Binding(
                    row.getString(1), row.getString(2), row.getString(3), row.getString(4), row.getString(5));
        }));
    }

    private record Binding(
            String organization,
            @Nullable String workspace,
            @Nullable String account,
            @Nullable String person,
            @Nullable String slackUsers) {}

    private void bind(Binding binding) {
        jdbc.queryForList(
                """
                SELECT pg_catalog.set_config(s.name, COALESCE(s.value, ''), true) FROM (VALUES
                    ('hephaestus.organization_id', ?), ('hephaestus.owner_workspace', ?),
                    ('hephaestus.owner_account', ?), ('hephaestus.owner_person', ?),
                    ('hephaestus.owner_slack_users', ?)) s(name, value)
                """,
                String.class,
                binding.organization(),
                binding.workspace(),
                binding.account(),
                binding.person(),
                binding.slackUsers());
    }
}
