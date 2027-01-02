package de.tum.cit.aet.hephaestus.context.connections.integrations.notebook;

import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.Snapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.notebook.Notebook.Visibility;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.springframework.jdbc.core.simple.JdbcClient;

record ReadNotes(JdbcClient jdbc) implements AccessRule<Visibility>, ItemReads.Source<String, String, Visibility> {
    private static final String VISIBLE = """
            n.workspace_id = :workspace AND n.connection_id = :connection AND :allowed AND n.author_subject = :subject AND n.published AND EXISTS (
                SELECT FROM public.active_reader r
                WHERE r.workspace_id=n.workspace_id AND r.connection_id=n.connection_id AND r.subject=n.author_subject
                  AND r.account_id=:account AND r.active)
            AND (:all OR n.note_id IN (:ids))
            """;
    private static final String NOTES = "SELECT n.body FROM notebook.note n WHERE " + VISIBLE;

    @Override
    public Visibility decide(Reader reader, Request request) {
        boolean allowed = reader.subjects().size() == 1 && request.fields().contains("body");
        return new Visibility(
                reader.workspaceId(),
                reader.connectionId(),
                reader.accountId(),
                allowed ? reader.subjects().iterator().next() : "",
                allowed);
    }

    private JdbcClient.StatementSpec query(ItemAccess<Visibility> access, String sql) {
        var condition = access.parameters();
        var permitted = access.permitted();
        var ids = permitted.orElseGet(Set::of);
        return jdbc.sql(sql)
                .param("workspace", condition.workspaceId())
                .param("connection", condition.connectionId())
                .param("account", condition.accountId())
                .param("subject", condition.subject())
                .param("allowed", condition.allowed() && (permitted.isEmpty() || !ids.isEmpty()))
                .param("all", permitted.isEmpty())
                .param("ids", ids.isEmpty() ? List.of("") : List.copyOf(ids));
    }

    @Override
    public List<String> list(ItemAccess<Visibility> access, int offset, int limit) {
        return query(access, NOTES + " ORDER BY n.note_id OFFSET :offset LIMIT :limit")
                .param("offset", offset)
                .param("limit", limit)
                .query(String.class)
                .list()
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    @Override
    public long count(ItemAccess<Visibility> access) {
        return query(access, "SELECT count(*) FROM notebook.note n WHERE " + VISIBLE)
                .query(Long.class)
                .single();
    }

    @Override
    public Optional<String> get(ItemAccess<Visibility> access, String id) {
        return query(access, NOTES + " AND n.note_id=:id")
                .param("id", id)
                .query(String.class)
                .optional();
    }

    @Override
    public Optional<String> evidence(ItemAccess<Visibility> access, Snapshot snapshot) {
        if (snapshot.eventId().isPresent()) {
            return query(
                            access,
                            "SELECT n.events ->> :event FROM notebook.note n WHERE " + VISIBLE
                                    + " AND n.note_id=:id AND n.revision=:revision AND jsonb_exists(n.events, :event)")
                    .param("id", snapshot.item())
                    .param("revision", snapshot.evidenceVersion())
                    .param("event", snapshot.eventId().orElseThrow())
                    .query(String.class)
                    .optional();
        }
        return query(access, NOTES + " AND n.note_id=:id AND n.revision=:revision")
                .param("id", snapshot.item())
                .param("revision", snapshot.evidenceVersion())
                .query(String.class)
                .optional();
    }
}
