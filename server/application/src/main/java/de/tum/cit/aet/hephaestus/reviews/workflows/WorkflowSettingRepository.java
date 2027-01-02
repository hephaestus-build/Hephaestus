package de.tum.cit.aet.hephaestus.reviews.workflows;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Whether each Workflow of the workspace is on, and which of its events start a Review. */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkflowSettingRepository {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    /** @param events each event that the file names, in its order */
    record Setting(
            String key,
            String name,
            String itemKind,
            boolean on,
            @Nullable Instant turnedOffAt,
            List<String> events,
            Set<String> eventsOff,
            List<Practice> practices,
            @Nullable String madeFrom,
            boolean editedByHand) {
        Setting {
            events = List.copyOf(events);
            eventsOff = Set.copyOf(eventsOff);
            practices = List.copyOf(practices);
        }
    }

    /** A practice by whose right the Workflow asks, with its name of today. */
    record Practice(String key, String name, boolean archived) {}

    /** A Workflow that follows a practice, at the version that is on, or that is on again when an admin turns it on. */
    record Following(String workflow, String itemKind, long practiceVersionId) {}

    /** A Workflow that was never on, such as a draft, has no setting yet. */
    @Transactional(readOnly = true)
    public List<Setting> all(long workspaceId) {
        return read(workspaceId);
    }

    private List<Setting> read(long workspaceId) {
        return jdbc.sql("""
                SELECT h.workflow_key,coalesce(v.runtime_package->'graph'->>'name',h.workflow_key) AS name,
                  v.review_on->>'item' AS item_kind,h.off_version_id IS NULL AS is_on,h.turned_off_at,
                  array(SELECT e.event FROM jsonb_array_elements_text(v.review_on->'events') WITH ORDINALITY e(event,n)
                    ORDER BY e.n) AS events,
                  array(SELECT o.event FROM reviews.workflow_event_off o
                    WHERE o.workspace_id=h.workspace_id AND o.workflow_key=h.workflow_key) AS events_off,
                  coalesce((SELECT jsonb_agg(DISTINCT jsonb_build_object('key',e.key,'name',n.name,
                      'archived',e.state='ARCHIVED'))
                    FROM reviews.workflow_version_criterion w
                    JOIN reviews.criterion_basis b ON b.criterion_version_id=w.criterion_version_id
                      AND b.workspace_id=w.workspace_id
                    JOIN public.learning_entry_view e ON e.id=b.learning_entry_id AND e.workspace_id=b.workspace_id
                    JOIN public.learning_entry_version_view n ON n.id=e.current_version_id
                      AND n.workspace_id=e.workspace_id
                    WHERE w.workflow_version_id=v.id AND w.workspace_id=v.workspace_id),'[]') AS practices,
                  (SELECT e.key FROM workflow_version m JOIN public.learning_entry_view e ON e.id=m.learning_entry_id
                      AND e.workspace_id=m.workspace_id
                    WHERE m.workspace_id=h.workspace_id AND m.workflow_key=h.workflow_key
                    ORDER BY m.id LIMIT 1) AS made_from,
                  v.learning_entry_id IS NULL AS no_longer_follows
                FROM workflow_head h JOIN workflow_version v ON v.workspace_id=h.workspace_id
                  AND v.workflow_key=h.workflow_key AND v.id=coalesce(h.active_version_id,h.off_version_id)
                WHERE h.workspace_id=:workspace AND v.review_on IS NOT NULL
                ORDER BY h.workflow_key
                """)
                .param("workspace", workspaceId)
                .query((row, _) -> {
                    var madeFrom = row.getString("made_from");
                    var off = row.getObject("turned_off_at", OffsetDateTime.class);
                    return new Setting(
                            row.getString("workflow_key"),
                            row.getString("name"),
                            row.getString("item_kind"),
                            row.getBoolean("is_on"),
                            off == null ? null : off.toInstant(),
                            List.of((String[]) row.getArray("events").getArray()),
                            Set.of((String[]) row.getArray("events_off").getArray()),
                            List.of(json.readValue(row.getString("practices"), Practice[].class)),
                            madeFrom,
                            madeFrom != null && row.getBoolean("no_longer_follows"));
                })
                .list();
    }

    /** Two admins change one Workflow in turn. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Setting> lock(long workspaceId, String workflow) {
        jdbc.sql("SELECT 1 FROM workflow_head WHERE workspace_id=:workspace AND workflow_key=:workflow FOR UPDATE")
                .param("workspace", workspaceId)
                .param("workflow", workflow)
                .query(Integer.class)
                .optional();
        return read(workspaceId).stream()
                .filter(one -> one.key().equals(workflow))
                .findFirst();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void turnOff(long workspaceId, String workflow, Instant at) {
        jdbc.sql("""
                UPDATE workflow_head SET off_version_id=active_version_id,active_version_id=NULL,
                  turned_off_at=CAST(:at AS timestamptz)
                WHERE workspace_id=:workspace AND workflow_key=:workflow AND active_version_id IS NOT NULL
                """)
                .param("at", at.toString())
                .param("workspace", workspaceId)
                .param("workflow", workflow)
                .update();
    }

    /** The version that was on when an admin turned the Workflow off is on again. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void turnOn(long workspaceId, String workflow) {
        jdbc.sql("""
                UPDATE workflow_head SET active_version_id=off_version_id,off_version_id=NULL
                WHERE workspace_id=:workspace AND workflow_key=:workflow AND off_version_id IS NOT NULL
                """)
                .param("workspace", workspaceId)
                .param("workflow", workflow)
                .update();
    }

    /** The Workflows whose version follows this practice. One that an admin edited by hand follows no practice. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Following> following(long workspaceId, long entry) {
        return jdbc.sql("""
                SELECT h.workflow_key,v.review_on->>'item' AS item_kind,v.learning_entry_version_id
                FROM workflow_head h JOIN workflow_version v ON v.workspace_id=h.workspace_id
                  AND v.workflow_key=h.workflow_key AND v.id=coalesce(h.active_version_id,h.off_version_id)
                WHERE h.workspace_id=:workspace AND v.learning_entry_id=:entry ORDER BY h.workflow_key
                """)
                .param("workspace", workspaceId)
                .param("entry", entry)
                .query((row, _) -> new Following(
                        row.getString("workflow_key"),
                        row.getString("item_kind"),
                        row.getLong("learning_entry_version_id")))
                .list();
    }

    /** A version in use, or a draft, whose questions ask by earlier words of a practice. */
    record Outdated(String workflow, long version) {}

    /**
     * The versions that an admin wrote or that came with the release, also those of a Workflow that is off. A Workflow
     * that was made from a practice has words of it in its files, so {@link #following} names it or an admin edited it.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<Outdated> outdated(long workspaceId, long entry) {
        return jdbc.sql("""
                SELECT DISTINCT h.workflow_key,w.workflow_version_id
                FROM workflow_head h
                JOIN reviews.workflow_version_criterion w ON w.workspace_id=h.workspace_id AND w.workflow_key=h.workflow_key
                  AND w.workflow_version_id IN (h.active_version_id,h.off_version_id,h.draft_version_id)
                JOIN reviews.criterion_basis b ON b.workspace_id=w.workspace_id
                  AND b.criterion_version_id=w.criterion_version_id
                JOIN public.learning_entry_view e ON e.workspace_id=b.workspace_id AND e.id=b.learning_entry_id
                WHERE h.workspace_id=:workspace AND e.id=:entry AND b.learning_entry_version_id<>e.current_version_id
                  AND NOT EXISTS (SELECT FROM workflow_version m WHERE m.workspace_id=h.workspace_id
                    AND m.workflow_key=h.workflow_key AND m.learning_entry_id IS NOT NULL)
                ORDER BY h.workflow_key,w.workflow_version_id
                """)
                .param("workspace", workspaceId)
                .param("entry", entry)
                .query((row, _) -> new Outdated(row.getString("workflow_key"), row.getLong("workflow_version_id")))
                .list();
    }

    /** Puts a version in each place of the earlier one. A change of the draft makes an open edit of it start again. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void replace(long workspaceId, Outdated earlier, long version) {
        jdbc.sql("""
                UPDATE workflow_head SET
                  active_version_id=CASE active_version_id WHEN :earlier THEN :version ELSE active_version_id END,
                  off_version_id=CASE off_version_id WHEN :earlier THEN :version ELSE off_version_id END,
                  draft_version_id=CASE draft_version_id WHEN :earlier THEN :version ELSE draft_version_id END,
                  draft_revision=draft_revision+CASE draft_version_id WHEN :earlier THEN 1 ELSE 0 END
                WHERE workspace_id=:workspace AND workflow_key=:workflow
                """)
                .param("earlier", earlier.version())
                .param("version", version)
                .param("workspace", workspaceId)
                .param("workflow", earlier.workflow())
                .update();
    }

    /** The key of the Workflow that was made from this practice, also after an admin edited it by hand. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<String> madeFrom(long workspaceId, long entry) {
        return jdbc.sql("""
                SELECT workflow_key FROM workflow_version WHERE workspace_id=:workspace AND learning_entry_id=:entry
                ORDER BY id LIMIT 1
                """)
                .param("workspace", workspaceId)
                .param("entry", entry)
                .query(String.class)
                .optional();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public boolean isTaken(long workspaceId, String workflow) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT FROM workflow_head WHERE workspace_id=:workspace AND workflow_key=:workflow)
                  OR EXISTS (SELECT FROM workflow_version WHERE workspace_id=:workspace AND workflow_key=:workflow)
                """)
                .param("workspace", workspaceId)
                .param("workflow", workflow)
                .query(Boolean.class)
                .single();
    }

    /** Puts a version in use. Without {@code on}, a Workflow that is off gets it for when it is on again. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void use(long workspaceId, String workflow, long version, boolean on) {
        jdbc.sql("""
                UPDATE workflow_head SET setting_revision=setting_revision+1,active_blocked_reason=NULL,
                  active_version_id=CASE WHEN :on OR off_version_id IS NULL THEN :version END,
                  off_version_id=CASE WHEN NOT :on AND off_version_id IS NOT NULL THEN :version END
                WHERE workspace_id=:workspace AND workflow_key=:workflow
                """)
                .param("on", on)
                .param("version", version)
                .param("workspace", workspaceId)
                .param("workflow", workflow)
                .update();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void eventsOff(long workspaceId, String workflow, Collection<String> events) {
        jdbc.sql("DELETE FROM reviews.workflow_event_off WHERE workspace_id=:workspace AND workflow_key=:workflow")
                .param("workspace", workspaceId)
                .param("workflow", workflow)
                .update();
        jdbc.sql("""
                INSERT INTO reviews.workflow_event_off(workspace_id,workflow_key,event)
                SELECT :workspace,:workflow,unnest(CAST(:events AS text[]))
                """)
                .param("workspace", workspaceId)
                .param("workflow", workflow)
                .param("events", events.toArray(String[]::new))
                .update();
    }
}
