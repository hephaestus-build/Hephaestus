package de.tum.cit.aet.hephaestus.learning.version;

import de.tum.cit.aet.hephaestus.context.evidence.WorkflowVocabulary;
import de.tum.cit.aet.hephaestus.learning.catalog.CatalogLock;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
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
    private final WorkflowVocabulary vocabulary;
    private final WorkflowFiles files;
    private final Criteria criteria;
    private final OwnerScope owners;
    private final WorkspaceLocks workspaces;
    private final StandingWorkspaceAccess access;
    private final CatalogLock catalog;
    private final EntityManager em;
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
            JsonNode declarations,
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
        return versions.heads(ws).stream()
                .map(head -> new Summary(
                        head.getWorkflowKey(),
                        head.getName(),
                        id(head.getActiveVersionId()),
                        id(head.getDraftVersionId())))
                .toList();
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

    /** A new folder supplies its own role declarations before it has a published graph. */
    public JsonNode declarations(long ws, Set<String> kinds, String source) {
        return vocabulary.declarations(ws, kinds, files.meta(source).models());
    }

    private static @Nullable String id(@Nullable Long value) {
        return value == null ? null : value.toString();
    }

    /** Whether {@code state} has a draft that is neither the version in use nor the package of a practice's version. */
    @Transactional(readOnly = true)
    public boolean hasNewerDraft(long ws, State state) {
        var draft = state.draft();
        return draft != null
                && !draft.equals(state.active())
                && !versions.isCurrentInPractice(ws, Long.parseLong(draft));
    }

    @Transactional
    public State read(long ws, long account, String key, @Nullable String version, boolean lock) {
        return load(ws, account, key, version, lock);
    }

    private State load(long ws, long account, String key, @Nullable String version, boolean lock) {
        if (!WorkflowFiles.isKey(key)) throw new InvalidInputException("Choose a workflow key.");
        authorize(ws, account, lock);
        if (lock) versions.addHead(ws, key);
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
            select new de.tum.cit.aet.hephaestus.learning.version.WorkflowDrafts$Version(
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
        var links = new TreeMap<String, String>();
        var kinds = new TreeSet<String>();
        for (var link : versions.practicesOf(ws, key)) {
            links.put(link.getSlug(), Long.toString(link.getVersionId()));
            kinds.add(link.getKind());
        }
        var roles = compiled == null
                ? List.<String>of()
                : compiled.path("graph").path("roles").propertyNames();
        return new State(
                active,
                draft,
                head == null ? 0 : head.getDraftRevision(),
                head == null ? 0 : head.getSettingRevision(),
                Map.copyOf(links),
                vocabulary.declarations(ws, kinds, roles),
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

    /** The draft, its revision and the practice versions that the admin read, with the files to store. */
    @NamedInterface(name = "version", propagate = false)
    public record Edit(
            @Nullable String expected,
            long revision,
            Map<String, String> bases,
            Map<String, String> files,
            JsonNode compiled) {}

    @Transactional
    public boolean edit(long ws, long account, String key, Edit edit) {
        var state = load(ws, account, key, null, true);
        if (!Objects.equals(edit.expected(), state.draft())
                || edit.revision() != state.draftRevision()
                || !state.practices().equals(edit.bases())) return false;
        var files = edit.files();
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
                        edit.compiled())));
        if (!files.equals(stored.getFiles()) || stored.getRuntimePackage() == null) throw unknown();
        criteria.publish(ws, key, stored.getId());
        var head = em.find(WorkflowHead.class, new WorkflowHead.Id(ws, key));
        if (!Objects.equals(head.getDraftVersionId(), stored.getId())) head.draft(stored.getId());
        return true;
    }

    /** A setting to record, with the version to adopt, if any. An automatic adoption adopts only the draft. */
    @NamedInterface(name = "version", propagate = false)
    public record Decision(
            JsonNode setting,
            @Nullable String version,
            @Nullable JsonNode adoption,
            boolean automatic) {}

    @Transactional
    public boolean decide(long ws, long account, String key, State expected, Decision decision) {
        var version = decision.version();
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
            if (decision.automatic() && !version.equals(current.draft())) return false;
            // No automatic adoption turns on a workflow that an admin turned off.
            if (decision.automatic() && head.getOffVersionId() != null) return false;
            head.adopt(selected.id());
        }
        em.persist(new WorkflowDecision(
                head,
                clock.instant(),
                decision.automatic() && decision.adoption() == null ? null : account,
                decision.setting(),
                decision.adoption()));
        return true;
    }
}
