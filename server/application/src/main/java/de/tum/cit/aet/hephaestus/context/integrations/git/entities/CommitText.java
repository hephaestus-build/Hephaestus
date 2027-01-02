package de.tum.cit.aet.hephaestus.context.integrations.git.entities;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemQueryRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure.Request;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The commit messages of a person. They tell the other stores what to look for. The erasure of the actor clears the
 * message of a commit that links the person. {@link #clear} does it where only the address names them.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class CommitText implements TextErasure.Store {
    private static final String USED_BY_WORKSPACE = "EXISTS (SELECT 1 " + ScmItemQueryRepository.ROOT_ITEMS
            + " WHERE root.workspace_id=:workspace AND place.id=a.repository_id)";
    private static final String UNLINKED =
            "NOT EXISTS (SELECT FROM git.actor_account l WHERE l.actor_id=a.id AND l.until IS NULL AND l.user_id IS NOT NULL)";

    private final NamedParameterJdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private final CommitEmailErasure emails;

    @Override
    public Set<String> tables() {
        return Set.of("git.commit");
    }

    @Override
    public void collect(Request request, Consumer<String> words) {
        // The import that grants access to the repository belongs to this workspace. The actor can have no account.
        OrganizationJobs.workspace(request.workspaceId())
                .run(() -> transactions.executeWithoutResult(status -> collectMessages(request, words)));
    }

    private void collectMessages(Request request, Consumer<String> words) {
        long workspace = request.workspaceId();
        read(
                words,
                """
                JOIN git.actor_account l ON l.actor_id=a.id AND l.until IS NULL
                WHERE l.user_id=ANY(:users)
                """,
                Map.of(
                        "workspace",
                        workspace,
                        "users",
                        new SqlArrayValue("bigint", request.person().userIds().toArray())));
        emails.unlinkedOf(request.person(), server -> unlinkedAddresses(workspace, server))
                .forEach((server, addresses) -> read(
                        words,
                        "WHERE a.repository_id IN (SELECT id FROM git.repository WHERE server_id=:server)"
                                + " AND lower(a.email)=ANY(:addresses) AND " + UNLINKED + " "
                                + CommitErasureRepository.NOT_ANOTHERS,
                        Map.of(
                                "workspace",
                                workspace,
                                "server",
                                server,
                                "addresses",
                                new SqlArrayValue("text", addresses.toArray()))));
    }

    private void read(Consumer<String> words, String condition, Map<String, ?> parameters) {
        jdbc.query("""
                SELECT bool_or(ca.role<>'COMMITTER'),gc.message,gc.message_body FROM git.commit gc
                JOIN git.commit_actor ca ON ca.commit_id=gc.id JOIN git.actor a ON a.id=ca.actor_id
                """ + condition + " AND " + USED_BY_WORKSPACE + " GROUP BY gc.id", parameters, (RowCallbackHandler)
                row -> {
                    // The person took part in this workspace, so the other stores look for their name.
                    words.accept("");
                    if (!row.getBoolean(1)) return;
                    words.accept(row.getString(2));
                    String body = row.getString(3);
                    if (body != null) words.accept(body);
                });
    }

    private List<String> unlinkedAddresses(long workspace, long server) {
        return jdbc.query(
                """
                SELECT DISTINCT lower(a.email) FROM git.actor a JOIN git.repository r ON r.id=a.repository_id
                WHERE r.server_id=:server AND a.email<>'' AND\s""" + UNLINKED + " AND " + USED_BY_WORKSPACE,
                Map.of("workspace", workspace, "server", server),
                (row, index) -> Objects.requireNonNull(row.getString(1)));
    }

    /** The steps of the erasure name a linked commit. This store clears the others, now that the search has ended. */
    @Override
    public void clear(PersonScope person) {
        emails.removeUnlinked(person);
    }

    @Override
    public long replace(Request request, UnaryOperator<String> redact) {
        return 0;
    }
}
