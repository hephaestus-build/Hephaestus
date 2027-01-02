package de.tum.cit.aet.hephaestus.learning.material;

import de.tum.cit.aet.hephaestus.learning.material.contract.LearningKind;
import de.tum.cit.aet.hephaestus.learning.material.contract.LearningState;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningContentDTO;
import de.tum.cit.aet.hephaestus.learning.material.dto.LearningPictureDTO;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * The entries of a workspace with their versions. The caller has bound the workspace, or row security refuses the
 * statement. Every change of an entry also holds the lock of the workspace.
 */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class LearningEntryRepository {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    public record Entry(
            long id,
            String key,
            LearningKind kind,
            LearningState state,
            @Nullable Long currentVersionId,
            @Nullable Integer currentVersion,
            @Nullable String catalogKey,
            @Nullable Long catalogVersionId) {}

    /** @param publishedAt null for the draft */
    public record Version(
            long id,
            int number,
            LearningContentDTO content,
            boolean fromCatalog,
            @Nullable String sourceCommit,
            @Nullable Long createdBy,
            @Nullable Long updatedBy,
            Instant updatedAt,
            int revision,
            @Nullable Instant publishedAt) {}

    /** What a list says of a published version. Its page and its pictures are in {@link #published}. */
    public record PublishedVersion(
            long id,
            int number,
            String name,
            String summary,
            boolean fromCatalog,
            @Nullable String sourceCommit,
            @Nullable Long createdBy,
            Instant publishedAt) {}

    private static final String VERSION = """
        SELECT v.*,coalesce((SELECT jsonb_agg(jsonb_build_object('fileName',p.file_name,'svg',p.svg) ORDER BY p.file_name)
            FROM public.learning_entry_picture p
            WHERE p.learning_entry_version_id=v.id AND p.workspace_id=v.workspace_id),'[]') AS pictures
        FROM public.learning_entry_version v WHERE v.workspace_id=:workspace
        """;

    private static final String ENTRY = """
        SELECT e.id,e.key,e.kind,e.state,e.current_version_id,v.number AS current_version,e.catalog_key,
          e.catalog_version_id
        FROM public.learning_entry e
        LEFT JOIN public.learning_entry_version v ON v.id=e.current_version_id AND v.workspace_id=e.workspace_id
        WHERE e.workspace_id=:workspace
        """;

    public Optional<Entry> find(long workspace, String key) {
        return jdbc.sql(ENTRY + " AND e.key=:key")
                .param("workspace", workspace)
                .param("key", key)
                .query(LearningEntryRepository::entry)
                .optional();
    }

    /** The competencies in their order, then the material by its key. */
    public List<Entry> all(long workspace) {
        return jdbc.sql(
                        ENTRY
                                + " ORDER BY e.kind<>'COMPETENCY',CASE e.kind WHEN 'COMPETENCY' THEN e.position ELSE 0 END,e.key")
                .param("workspace", workspace)
                .query(LearningEntryRepository::entry)
                .list();
    }

    private static Entry entry(ResultSet row, int ignored) throws SQLException {
        return new Entry(
                row.getLong("id"),
                row.getString("key"),
                LearningKind.valueOf(row.getString("kind")),
                LearningState.valueOf(row.getString("state")),
                row.getObject("current_version_id", Long.class),
                row.getObject("current_version", Integer.class),
                row.getString("catalog_key"),
                row.getObject("catalog_version_id", Long.class));
    }

    /** Adds an entry without a version. A competency comes after the others. */
    public long add(long workspace, String key, LearningKind kind, @Nullable String icon, @Nullable String color) {
        return jdbc.sql("""
                INSERT INTO public.learning_entry(workspace_id,key,kind,icon,color,position)
                SELECT :workspace,:key,:kind,:icon,:color,coalesce(max(position)+1,0)
                FROM public.learning_entry WHERE workspace_id=:workspace AND kind=:kind RETURNING id
                """)
                .param("workspace", workspace)
                .param("key", key)
                .param("kind", kind.name())
                .param("icon", icon)
                .param("color", color)
                .query(Long.class)
                .single();
    }

    /** These versions by their id. */
    public Map<Long, Version> versions(long workspace, Collection<Long> ids) {
        return jdbc
                .sql(VERSION + " AND v.id=ANY(:ids)")
                .param("workspace", workspace)
                .param("ids", ids.toArray(Long[]::new))
                .query(this::version)
                .list()
                .stream()
                .collect(Collectors.toMap(Version::id, Function.identity()));
    }

    public Optional<Version> draft(long workspace, long entry) {
        return jdbc.sql(VERSION + " AND v.learning_entry_id=:entry AND v.published_at IS NULL AND NOT v.from_catalog")
                .param("workspace", workspace)
                .param("entry", entry)
                .query(this::version)
                .optional();
    }

    /** The entries that have a draft. */
    public Set<Long> withDraft(long workspace) {
        return jdbc.sql("""
                SELECT learning_entry_id FROM public.learning_entry_version
                WHERE workspace_id=:workspace AND published_at IS NULL AND NOT from_catalog
                """)
                .param("workspace", workspace)
                .query((row, _) -> row.getLong("learning_entry_id"))
                .set();
    }

    /** The published versions, newest first. */
    public List<PublishedVersion> published(long workspace, long entry) {
        return jdbc.sql("""
                SELECT id,number,name,summary,from_catalog,source_commit,created_by_id,published_at
                FROM public.learning_entry_version
                WHERE workspace_id=:workspace AND learning_entry_id=:entry AND published_at IS NOT NULL
                ORDER BY number DESC
                """)
                .param("workspace", workspace)
                .param("entry", entry)
                .query((row, _) -> new PublishedVersion(
                        row.getLong("id"),
                        row.getInt("number"),
                        row.getString("name"),
                        row.getString("summary"),
                        row.getBoolean("from_catalog"),
                        row.getString("source_commit"),
                        row.getObject("created_by_id", Long.class),
                        row.getTimestamp("published_at").toInstant()))
                .list();
    }

    public Optional<Version> published(long workspace, long entry, int number) {
        return jdbc.sql(VERSION + " AND v.learning_entry_id=:entry AND v.published_at IS NOT NULL AND v.number=:number")
                .param("workspace", workspace)
                .param("entry", entry)
                .param("number", number)
                .query(this::version)
                .optional();
    }

    private Version version(ResultSet row, int ignored) throws SQLException {
        var published = row.getTimestamp("published_at");
        return new Version(
                row.getLong("id"),
                row.getInt("number"),
                new LearningContentDTO(
                        row.getString("name"),
                        row.getString("summary"),
                        row.getString("page"),
                        List.of(json.readValue(row.getString("pictures"), LearningPictureDTO[].class))),
                row.getBoolean("from_catalog"),
                row.getString("source_commit"),
                row.getObject("created_by_id", Long.class),
                row.getObject("updated_by_id", Long.class),
                row.getTimestamp("updated_at").toInstant(),
                row.getInt("revision"),
                published == null ? null : published.toInstant());
    }

    /** Adds the next version as the draft of an admin. The database refuses a second draft of one entry. */
    public long addDraft(long workspace, long entry, LearningContentDTO content, long account) {
        return addVersion(workspace, entry, content, false, account);
    }

    /** Adds the words of the catalog as a published version that is not in use. A draft stays next to it. */
    public long addFromCatalog(long workspace, long entry, LearningContentDTO content) {
        long version = addVersion(workspace, entry, content, true, null);
        publish(workspace, version);
        return version;
    }

    private long addVersion(
            long workspace, long entry, LearningContentDTO content, boolean fromCatalog, @Nullable Long account) {
        long version = jdbc.sql("""
                INSERT INTO public.learning_entry_version(workspace_id,learning_entry_id,number,name,summary,page,
                    from_catalog,created_by_id,updated_by_id)
                SELECT :workspace,:entry,coalesce(max(number),0)+1,:name,:summary,:page,:fromCatalog,:account,:account
                FROM public.learning_entry_version WHERE workspace_id=:workspace AND learning_entry_id=:entry
                RETURNING id
                """)
                .param("workspace", workspace)
                .param("entry", entry)
                .param("name", content.name())
                .param("summary", content.summary())
                .param("page", content.page())
                .param("fromCatalog", fromCatalog)
                .param("account", account)
                .query(Long.class)
                .single();
        addPictures(workspace, version, content.pictures());
        return version;
    }

    public void saveDraft(long workspace, long version, LearningContentDTO content, @Nullable Long account) {
        jdbc.sql("""
                UPDATE public.learning_entry_version SET name=:name,summary=:summary,page=:page,updated_by_id=:account,
                    updated_at=now(),revision=nextval('public.learning_draft_revision_seq')
                WHERE workspace_id=:workspace AND id=:version
                """)
                .param("workspace", workspace)
                .param("version", version)
                .param("name", content.name())
                .param("summary", content.summary())
                .param("page", content.page())
                .param("account", account)
                .update();
        jdbc.sql(
                        "DELETE FROM public.learning_entry_picture WHERE workspace_id=:workspace AND learning_entry_version_id=:version")
                .param("workspace", workspace)
                .param("version", version)
                .update();
        addPictures(workspace, version, content.pictures());
    }

    private void addPictures(long workspace, long version, Collection<LearningPictureDTO> pictures) {
        for (var picture : pictures)
            jdbc.sql("""
                    INSERT INTO public.learning_entry_picture(workspace_id,learning_entry_version_id,file_name,svg)
                    VALUES (:workspace,:version,:name,:svg)
                    """)
                    .param("workspace", workspace)
                    .param("version", version)
                    .param("name", picture.fileName())
                    .param("svg", picture.svg())
                    .update();
    }

    public void deleteDraft(long workspace, long version) {
        jdbc.sql("""
                DELETE FROM public.learning_entry_version
                WHERE workspace_id=:workspace AND id=:version AND published_at IS NULL
                """).param("workspace", workspace).param("version", version).update();
    }

    /** From now on the version stays as it is. It gets the newest number, also if others came after the draft. */
    public void publish(long workspace, long version) {
        jdbc.sql("""
                UPDATE public.learning_entry_version v SET published_at=now(),
                    revision=nextval('public.learning_draft_revision_seq'),
                    number=greatest(v.number,(SELECT max(o.number)+1 FROM public.learning_entry_version o
                        WHERE o.workspace_id=v.workspace_id AND o.learning_entry_id=v.learning_entry_id AND o.id<>v.id))
                WHERE v.workspace_id=:workspace AND v.id=:version
                """).param("workspace", workspace).param("version", version).update();
    }

    /** Makes a published version the words of the entry. A draft entry comes into use. */
    public void use(long workspace, long entry, long version) {
        jdbc.sql("""
                UPDATE public.learning_entry SET current_version_id=:version,
                    state=CASE state WHEN 'DRAFT' THEN 'ACTIVE' ELSE state END
                WHERE workspace_id=:workspace AND id=:entry
                """)
                .param("workspace", workspace)
                .param("entry", entry)
                .param("version", version)
                .update();
    }

    /** The published catalog text that the admin last took or declined. */
    public void decided(long workspace, long entry, String catalogKey, long version) {
        jdbc.sql("""
                UPDATE public.learning_entry SET catalog_key=:key,catalog_version_id=:version
                WHERE workspace_id=:workspace AND id=:entry
                """)
                .param("workspace", workspace)
                .param("entry", entry)
                .param("key", catalogKey)
                .param("version", version)
                .update();
    }

    public void setState(long workspace, long entry, LearningState state) {
        jdbc.sql("UPDATE public.learning_entry SET state=:state WHERE workspace_id=:workspace AND id=:entry")
                .param("workspace", workspace)
                .param("entry", entry)
                .param("state", state.name())
                .update();
    }

    /** Its versions, pictures and links go with it. */
    public void delete(long workspace, long entry) {
        jdbc.sql("DELETE FROM public.learning_entry WHERE workspace_id=:workspace AND id=:entry")
                .param("workspace", workspace)
                .param("entry", entry)
                .update();
    }

    public List<String> competenciesOf(long workspace, long material) {
        return jdbc.sql("""
                SELECT c.key FROM public.competency_material l
                JOIN public.learning_entry c ON c.id=l.competency_id AND c.workspace_id=l.workspace_id
                WHERE l.workspace_id=:workspace AND l.material_id=:material ORDER BY c.position,c.key
                """)
                .param("workspace", workspace)
                .param("material", material)
                .query((row, _) -> row.getString("key"))
                .list();
    }

    /** Puts the material last in each of these competencies. Answers how many of them exist. */
    public int explain(long workspace, Entry material, Collection<String> competencies) {
        if (competencies.isEmpty()) return 0;
        return jdbc.sql("""
                INSERT INTO public.competency_material(workspace_id,competency_id,material_id,material_kind,position)
                SELECT c.workspace_id,c.id,:material,:kind,coalesce((SELECT max(l.position)+1
                    FROM public.competency_material l WHERE l.competency_id=c.id AND l.workspace_id=c.workspace_id),0)
                FROM public.learning_entry c
                WHERE c.workspace_id=:workspace AND c.kind='COMPETENCY' AND c.key IN (:keys)
                """)
                .param("workspace", workspace)
                .param("material", material.id())
                .param("kind", material.kind().name())
                .param("keys", competencies)
                .update();
    }

    public void explainNoMore(long workspace, long material, Collection<String> competencies) {
        if (competencies.isEmpty()) return;
        jdbc.sql("""
                DELETE FROM public.competency_material l USING public.learning_entry c
                WHERE l.workspace_id=:workspace AND l.material_id=:material AND c.id=l.competency_id
                  AND c.workspace_id=l.workspace_id AND c.key IN (:keys)
                """)
                .param("workspace", workspace)
                .param("material", material)
                .param("keys", competencies)
                .update();
    }

    public LearningEntrySnapshot snapshot(long workspace, long entry) {
        return jdbc.sql("""
                SELECT e.*,v.number,coalesce(v.name,d.name) AS name,
                  array(SELECT m.key FROM public.competency_material l
                      JOIN public.learning_entry m ON m.id=l.material_id AND m.workspace_id=l.workspace_id
                      WHERE l.competency_id=e.id AND l.workspace_id=e.workspace_id ORDER BY l.position,m.key) AS material,
                  array(SELECT c.key FROM public.competency_material l
                      JOIN public.learning_entry c ON c.id=l.competency_id AND c.workspace_id=l.workspace_id
                      WHERE l.material_id=e.id AND l.workspace_id=e.workspace_id ORDER BY c.key) AS competencies
                FROM public.learning_entry e
                LEFT JOIN public.learning_entry_version v ON v.id=e.current_version_id AND v.workspace_id=e.workspace_id
                LEFT JOIN public.learning_entry_version d ON d.learning_entry_id=e.id AND d.workspace_id=e.workspace_id
                  AND d.published_at IS NULL AND NOT d.from_catalog
                WHERE e.workspace_id=:workspace AND e.id=:entry
                """)
                .param("workspace", workspace)
                .param("entry", entry)
                .query((row, _) -> new LearningEntrySnapshot(
                        row.getString("key"),
                        LearningKind.valueOf(row.getString("kind")),
                        LearningState.valueOf(row.getString("state")),
                        Objects.requireNonNull(row.getString("name")),
                        row.getObject("number", Integer.class),
                        row.getString("icon"),
                        row.getString("color"),
                        row.getString("catalog_key"),
                        List.of((String[]) row.getArray("material").getArray()),
                        List.of((String[]) row.getArray("competencies").getArray())))
                .single();
    }

    /** True only once in a workspace: for the caller that copies the catalog into it. */
    public boolean installing(long workspace) {
        return jdbc.sql("""
                INSERT INTO public.learning_settings(workspace_id,catalog_installed_at) VALUES (:workspace,now())
                ON CONFLICT (workspace_id) DO NOTHING
                """).param("workspace", workspace).update() == 1;
    }

    public void deleteAll(long workspace) {
        for (var table : List.of("learning_entry", "learning_settings"))
            jdbc.sql("DELETE FROM public." + table + " WHERE workspace_id=?")
                    .param(workspace)
                    .update();
    }
}
