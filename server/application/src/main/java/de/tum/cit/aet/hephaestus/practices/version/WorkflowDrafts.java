package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogLock;
import de.tum.cit.aet.hephaestus.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/** Immutable packages and the two independent pointers that choose what to edit and what to run. */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@NamedInterface(name = "version", propagate = false)
public class WorkflowDrafts {
    private final WorkflowVersionRepository versions;
    private final RuntimePackages packages;
    private final OwnerScope owners;
    private final WorkspaceLocks workspaces;
    private final StandingWorkspaceAccess access;
    private final CatalogLock catalog;
    private final EntityManager em;
    private final JdbcTemplate jdbc;
    private final Clock clock;

    @NamedInterface(name = "version", propagate = false)
    public record Summary(
            String key,
            String name,
            @Nullable String active,
            @Nullable String draft) {}

    @NamedInterface(name = "version", propagate = false)
    public record Version(String id, int version, String digest, boolean runnable, Instant createdAt) {}

    @NamedInterface(name = "version", propagate = false)
    public record State(
            @Nullable String active,
            @Nullable String draft,
            long draftRevision,
            long revision,
            Map<String, String> practices,
            @Nullable String version,
            Map<String, String> files,
            @Nullable JsonNode graph,
            List<Version> versions,
            @Nullable Long policyOwner,
            @Nullable JsonNode setting,
            List<JsonNode> history) {}

    @Transactional(readOnly = true)
    public List<Summary> list(long ws, long account) {
        authorize(ws, account, false);
        return jdbc.query(
                """
            SELECT h.workflow_key,coalesce(v.runtime_package->'graph'->>'name',h.workflow_key),
                h.active_version_id,h.draft_version_id
            FROM workflow_head h LEFT JOIN workflow_version v
                ON v.workspace_id=h.workspace_id AND v.workflow_key=h.workflow_key
                AND v.id=coalesce(h.draft_version_id,h.active_version_id)
            WHERE h.workspace_id=? ORDER BY h.workflow_key
            """,
                (row, n) -> new Summary(row.getString(1), row.getString(2), row.getString(3), row.getString(4)),
                ws);
    }

    private void authorize(long ws, long account, boolean write) {
        if (write) {
            catalog.acquire();
            if (workspaces.lockActive(ws).isEmpty()) throw unknown();
        }
        if (!access.mayAdminister(ws, account)) throw unknown();
        owners.ofWorkspaceJob(ws);
    }

    private static EntityNotFoundException unknown() {
        return new EntityNotFoundException("We could not find this workflow.");
    }

    private Map<String, String> practices(long ws, String key) {
        var links = new TreeMap<String, String>();
        jdbc.query(
                """
            SELECT p.slug,p.current_version_id FROM practice p JOIN practice_version v
              ON v.workspace_id=p.workspace_id AND v.id=p.current_version_id
            LEFT JOIN workflow_version w ON w.workspace_id=p.workspace_id AND w.id=v.workflow_version_id
            WHERE p.workspace_id=? AND coalesce(w.workflow_key,'default')=? ORDER BY p.id
            """,
                row -> {
                    links.put(row.getString(1), row.getString(2));
                },
                ws,
                key);
        return Map.copyOf(links);
    }

    private static @Nullable String id(@Nullable Long value) {
        return value == null ? null : value.toString();
    }

    @Transactional
    public State read(long ws, long account, String key, @Nullable String version, boolean lock) {
        return load(ws, account, key, version, lock);
    }

    private State load(long ws, long account, String key, @Nullable String version, boolean lock) {
        if (!WorkflowFiles.isKey(key)) throw new InvalidInputException("Choose a workflow key.");
        authorize(ws, account, lock);
        if (lock) jdbc.update("""
            INSERT INTO workflow_head(workspace_id,workflow_key,setting_revision)
            VALUES(?,?,0) ON CONFLICT DO NOTHING
            """, ws, key);
        var head = em.find(
                WorkflowHead.class,
                new WorkflowHead.Id(ws, key),
                lock ? LockModeType.PESSIMISTIC_WRITE : LockModeType.NONE);
        String active = head == null ? null : id(head.getActiveVersionId());
        String draft = head == null ? null : id(head.getDraftVersionId());
        String selected = version != null ? version : draft != null ? draft : active;
        var chosen = selected == null
                ? null
                : versions.findByWorkspaceIdAndWorkflowKeyAndId(ws, key, Long.parseLong(selected))
                        .orElseThrow(WorkflowDrafts::unknown);
        var compiled = chosen == null ? null : chosen.getRuntimePackage();
        var list = em.createQuery("""
            select new de.tum.cit.aet.hephaestus.practices.version.WorkflowDrafts$Version(
            cast(v.id as String),v.version,v.digest,case when v.runtimePackage is null then false else true end,v.createdAt)
            from WorkflowVersion v where v.workspaceId=:ws and v.workflowKey=:key order by v.version desc
            """, Version.class)
                .setParameter("ws", ws)
                .setParameter("key", key)
                .getResultList();
        var decisions = em.createQuery("""
            from WorkflowDecision d where d.workspaceId=:ws and d.workflowKey=:key order by d.revision desc
            """, WorkflowDecision.class)
                .setParameter("ws", ws)
                .setParameter("key", key)
                .getResultList();
        return new State(
                active,
                draft,
                head == null ? 0 : head.getDraftRevision(),
                head == null ? 0 : head.getSettingRevision(),
                practices(ws, key),
                selected,
                chosen == null ? Map.of() : chosen.getFiles(),
                compiled == null ? null : compiled.get("graph"),
                list,
                decisions.isEmpty() ? null : decisions.getFirst().getAdminId(),
                decisions.isEmpty() ? null : decisions.getFirst().getSetting(),
                decisions.stream()
                        .map(WorkflowDecision::getAdoption)
                        .filter(Objects::nonNull)
                        .toList());
    }

    @Transactional
    public boolean edit(
            long ws,
            long account,
            String key,
            @Nullable String expected,
            long revision,
            Map<String, String> bases,
            Map<String, String> files,
            JsonNode compiled) {
        var state = load(ws, account, key, null, true);
        if (!Objects.equals(expected, state.draft())
                || revision != state.draftRevision()
                || !state.practices().equals(bases)) return false;
        var digest = WorkflowFiles.digest(new TreeMap<>(files));
        var stored = versions.findByWorkspaceIdAndWorkflowKeyAndDigest(ws, key, digest)
                .orElseGet(() -> versions.saveAndFlush(new WorkflowVersion(
                        ws,
                        key,
                        state.versions().isEmpty()
                                ? 1
                                : state.versions().getFirst().version() + 1,
                        files,
                        digest,
                        compiled)));
        if (!files.equals(stored.getFiles()) || stored.getRuntimePackage() == null) throw unknown();
        var head = em.find(WorkflowHead.class, new WorkflowHead.Id(ws, key));
        if (!Objects.equals(head.getDraftVersionId(), stored.getId())) head.draft(stored.getId());
        return true;
    }

    @Transactional
    public boolean decide(
            long ws,
            long account,
            String key,
            State expected,
            JsonNode setting,
            @Nullable String version,
            @Nullable JsonNode adoption,
            boolean automatic) {
        var current = load(ws, account, key, null, true);
        if (current.revision() != expected.revision()
                || current.draftRevision() != expected.draftRevision()
                || !Objects.equals(current.active(), expected.active())
                || !current.practices().equals(expected.practices())) return false;
        var head = em.find(WorkflowHead.class, new WorkflowHead.Id(ws, key));
        if (version != null) {
            var selected = packages.published(ws, Long.parseLong(version))
                    .filter(p -> p.workflow().equals(key) && packages.dependenciesMatch(ws, p))
                    .orElseThrow(WorkflowDrafts::unknown);
            if (automatic && !version.equals(current.draft())) return false;
            head.adopt(selected.id());
        }
        em.persist(new WorkflowDecision(
                head, clock.instant(), automatic && adoption == null ? null : account, setting, adoption));
        return true;
    }
}
