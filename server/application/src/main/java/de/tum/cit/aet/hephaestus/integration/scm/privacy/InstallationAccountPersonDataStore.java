package de.tum.cit.aet.hephaestus.integration.scm.privacy;

import de.tum.cit.aet.hephaestus.core.privacy.spi.DefersSelectedRows;
import de.tum.cit.aet.hephaestus.core.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceNamespaceReservation;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceSlugService;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * The connections of workspaces installed on the person's own provider account. Their login is the namespace of the
 * workspace's repositories, like a repository's {@code owner/name}, so it stays while the workspace exists. Erasure
 * removes it from a purged workspace: its login, slug, display name and connection names give way to
 * {@code erased-<id>}, and {@link WorkspaceNamespaceReservation} tokens keep its slugs reserved. A selected
 * connection of a workspace that still exists waits for the workspace's purge, so the store defers it: after a Resume
 * the step runs over its whole frozen selection again.
 */
final class InstallationAccountPersonDataStore extends JdbcPersonDataStore implements DefersSelectedRows {
    static final String ERASED_DISPLAY_NAME = "Erased workspace";
    private static final int CANDIDATES = 50;
    private static final int RANDOM_CANDIDATES = 10;

    private final NamedParameterJdbcTemplate jdbc;
    private final WorkspaceNamespaceReservation reservations;
    private final WorkspaceSlugService slugs;

    InstallationAccountPersonDataStore(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            WorkspaceNamespaceReservation reservations,
            WorkspaceSlugService slugs) {
        super(
                jdbc,
                mapper,
                "installation_account",
                "connection",
                """
                t.kind IN ('GITHUB','GITLAB') AND EXISTS (SELECT 1 FROM workspace w
                    JOIN identity_provider p ON p.type=t.kind AND p.server_url=t.config->>'serverUrl'
                    JOIN "user" u ON u.provider_id=p.id
                    WHERE w.id=t.workspace_id AND w.account_type='USER' AND u.id=ANY(:users)
                      AND lower(u.login)=lower(w.account_login))
                """,
                "id,workspace_id,kind,display_name",
                "id",
                "",
                195);
        this.jdbc = jdbc;
        this.reservations = reservations;
        this.slugs = slugs;
    }

    @Override
    public long erase(PersonDataSelection selection, PersonScope frozenScope) {
        Map<Long, Namespace> purged = new LinkedHashMap<>();
        for (JsonNode row : querySelected(
                "json_build_object('connection',t.id,'workspace',w.id,'login',w.account_login,'slug',w.slug,"
                        + "'name',t.display_name)::text",
                "connection t JOIN workspace w ON w.id=t.workspace_id AND w.status='PURGED'",
                selection)) {
            var namespace = purged.computeIfAbsent(
                    row.path("workspace").asLong(),
                    id -> new Namespace(
                            id, row.path("login").asString(), row.path("slug").asString()));
            namespace.connections().add(row.path("connection").asLong());
            if (row.path("name").isString())
                namespace.names().add(row.path("name").asString());
        }
        long erased = 0;
        for (Namespace namespace : purged.values()) {
            erased += erase(namespace);
        }
        return erased;
    }

    private long erase(Namespace namespace) {
        String erasedSlug = replacement(namespace);
        var parameters = Map.<String, Object>of(
                "workspace",
                namespace.workspace(),
                "connections",
                new SqlArrayValue("bigint", namespace.connections().toArray()),
                "erasedSlug",
                erasedSlug,
                "displayName",
                ERASED_DISPLAY_NAME);
        // The slug trigger reserves the erased slug. The current slug and the slug that the login names, which
        // an earlier slug may have been, keep their reservations as tokens. A slug that another workspace uses now
        // keeps its plain reservation: it is that workspace's name, not this namespace's (#6172).
        jdbc.update(
                "UPDATE workspace SET account_login=:erasedSlug, slug=:erasedSlug, display_name=:displayName"
                        + " WHERE id=:workspace AND status='PURGED'",
                parameters);
        for (String reserved : new LinkedHashSet<>(List.of(namespace.slug(), slugs.label(namespace.login())))) {
            // The workspace's own slug is the erased one by now, so a current slug is another workspace's.
            if (slugs.isCurrentSlug(reserved)) continue;
            var reservation = Map.of("reserved", reserved, "token", reservations.slugToken(reserved));
            if (jdbc.update("DELETE FROM workspace_slug_reservation WHERE slug=:reserved", reservation) > 0) {
                jdbc.update(
                        "INSERT INTO workspace_slug_reservation(slug) VALUES (:token) ON CONFLICT DO NOTHING",
                        reservation);
            }
        }
        // A name of the namespace that is one of its replacement names keeps a token too. A later run of the step, as
        // after a Resume that adds rows, no longer sees that name, and the token keeps it from taking it (#6172).
        for (String name : namespace.names()) {
            if (name.isBlank()) continue;
            String label = slugs.label(name);
            if (isReplacement(namespace, label)) slugs.reserveAsToken(label);
        }
        return jdbc.update(
                "UPDATE connection SET display_name=:erasedSlug, config=config - 'orgLogin' WHERE id = ANY(:connections)",
                parameters);
    }

    private static boolean isReplacement(Namespace namespace, String name) {
        String base = "erased-" + namespace.workspace();
        return name.equals(base) || name.startsWith(base + "-");
    }

    /**
     * The name that replaces the namespace: {@code erased-<id>}, then {@code erased-<id>-<n>}, then a random suffix. A
     * candidate that equals a name of the namespace, case-folded or as a slug label (GitLab's {@code erased_42} labels
     * to {@code erased-42}), would keep that name, so it is skipped like an unavailable one (#6172).
     */
    private String replacement(Namespace namespace) {
        Set<String> kept = new HashSet<>();
        for (String name : namespace.names()) {
            if (name.isBlank()) continue;
            kept.add(name.toLowerCase(Locale.ROOT));
            kept.add(slugs.label(name));
        }
        String base = "erased-" + namespace.workspace();
        var candidates = Stream.concat(
                IntStream.rangeClosed(0, CANDIDATES).mapToObj(n -> n == 0 ? base : base + "-" + n),
                Stream.generate(() -> base + "-" + UUID.randomUUID().toString().substring(0, 8))
                        .limit(RANDOM_CANDIDATES));
        return candidates
                .filter(candidate -> !kept.contains(candidate) && slugs.isAvailable(candidate))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "No replacement name is free for erased workspace " + namespace.workspace()));
    }

    private record Namespace(long workspace, String login, String slug, List<Long> connections, List<String> names) {
        Namespace(long workspace, String login, String slug) {
            this(workspace, login, slug, new ArrayList<>(), new ArrayList<>(List.of(login, slug)));
        }
    }
}
