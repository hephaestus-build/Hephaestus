package de.tum.cit.aet.hephaestus.work.integrations.github;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubRequests.Conversation;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubSelection implements AccessRule<GitHubSelection.Scope> {
    private final RepositoryReadAccess access;
    private final JdbcClient jdbc;

    record Scope(long workspaceId, long connectionId, boolean system, Map<Source, Set<Feature>> features)
            implements AccessRule.AccessParameters {
        SqlArrayValue repositories(Feature feature) {
            return new SqlArrayValue("bigint", features.entrySet().stream()
                    .filter(entry -> entry.getKey().connectionId() == connectionId
                            && entry.getValue().contains(feature)
                            && (feature != Feature.FILES || entry.getValue().contains(Feature.CHANGES)))
                    .map(entry -> entry.getKey().repositoryId()).toArray());
        }
    }

    @Override
    public Scope decide(Reader reader, Request request) {
        boolean system = reader.accountId() == 0;
        if (system && !Set.of("WORK", "SHARED", "REVIEW").contains(request.purpose()))
            throw new SecurityException("No GitHub reader");
        return new Scope(reader.workspaceId(), reader.connectionId(), system,
                system ? Map.of() : access.features(reader.workspaceId(), reader.accountId()));
    }

    record Work(Receiver receiver, String id, String kind, String node, String repository, int number, long row,
            long repositoryId, String version, String updated, String title, String body,
            Set<PersonIdentity> writers, boolean acting) {
        Address address() {
            return new Address(kind, id, "description", Optional.empty(), Optional.of(updated));
        }

        GitHubChanges.Pull pull(String sha) {
            return new GitHubChanges.Pull(receiver, new Conversation(repository, number, true, Optional.empty()),
                    node, sha, writers);
        }

        @Override
        public String toString() {
            return kind + " " + id;
        }
    }

    private static final String VISIBLE = GitHubSubjects.SUBJECTS + """
            AND (? OR i.id=ANY(?))
            AND (? OR (i.kind='github.issue' AND r.id=ANY(?))
                   OR (i.kind='github.pull_request' AND r.id=ANY(?)))
            """;

    private JdbcClient.StatementSpec visible(ItemAccess<Scope> grant, boolean files, String filter) {
        var scope = grant.parameters();
        return jdbc.sql(VISIBLE + filter).params(scope.workspaceId(), scope.connectionId(), grant.permitted().isEmpty(),
                new SqlArrayValue("bigint", grant.permitted().orElse(Set.of()).stream().map(Long::valueOf).toArray()),
                scope.system(), scope.repositories(Feature.ISSUES),
                scope.repositories(files ? Feature.FILES : Feature.CHANGES));
    }

    private static List<Work> rows(Scope scope, JdbcClient.StatementSpec query) {
        var receiver = new Receiver(scope.workspaceId(), scope.connectionId());
        return query.query((row, index) -> {
            String updated = row.getTimestamp("updated_at").toInstant().toString();
            String author = row.getString("author");
            return new Work(receiver, row.getString("id"), row.getString("kind"), row.getString("node_id"),
                    row.getString("name_with_owner"), row.getInt("number"), row.getLong("row_id"),
                    row.getLong("repository_id"), Objects.requireNonNullElse(row.getString("head_sha"), updated),
                    updated, row.getString("title"), Objects.requireNonNullElse(row.getString("body"), ""),
                    author == null ? Set.of() : Set.of(new PersonIdentity(row.getLong("server_id"), author, null)),
                    row.getBoolean("acting"));
        }).list();
    }

    Optional<Work> one(ItemAccess<Scope> access, String id, boolean files) {
        if (!id.matches("[1-9][0-9]{0,18}")) return Optional.empty();
        return rows(access.parameters(), visible(access, files, " AND CAST(i.id AS text)=?").param(id))
                .stream().findFirst();
    }

    List<Work> list(ItemAccess<Scope> access, int offset, int limit) {
        return rows(access.parameters(), visible(access, false, " ORDER BY i.id LIMIT ? OFFSET ?").params(limit, offset));
    }

    long count(ItemAccess<Scope> access) {
        var scope = access.parameters();
        return jdbc.sql("SELECT count(*) FROM (" + VISIBLE + ") permitted")
                .params(scope.workspaceId(), scope.connectionId(), access.permitted().isEmpty(),
                        new SqlArrayValue("bigint", access.permitted().orElse(Set.of()).stream().map(Long::valueOf).toArray()),
                        scope.system(), scope.repositories(Feature.ISSUES), scope.repositories(Feature.CHANGES))
                .query(Long.class).single();
    }

    List<Work> find(ItemAccess<Scope> access, String kind) {
        return rows(access.parameters(), visible(access, false, " AND i.kind=? ORDER BY i.id").param(kind));
    }

    List<Work> follow(ItemAccess<Scope> access, Work source, int offset, int limit) {
        boolean incoming = ItemKind.GITHUB_ISSUE.equals(source.kind());
        String linked = incoming
                ? " AND i.kind='github.pull_request' AND w.id IN (SELECT pull_request_id FROM github.pull_request_closing_issue WHERE issue_id=?)"
                : " AND i.kind='github.issue' AND w.id IN (SELECT issue_id FROM github.pull_request_closing_issue WHERE pull_request_id=?)";
        return rows(access.parameters(), visible(access, false, linked + " ORDER BY i.id LIMIT ? OFFSET ?")
                .params(source.row(), limit, offset));
    }
}
