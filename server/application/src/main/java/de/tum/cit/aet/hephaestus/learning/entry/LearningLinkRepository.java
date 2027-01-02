package de.tum.cit.aet.hephaestus.learning.entry;

import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.learning.entry.LearningEntryRepository.Entry;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** What helps with what. The caller holds the lock of the workspace. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class LearningLinkRepository {
    private final JdbcClient jdbc;

    /** The types of these entries by their key. A key without an entry is absent. */
    public Map<String, LearningType> types(long workspace, Collection<String> keys) {
        return jdbc
                .sql("SELECT key,type FROM public.learning_entry WHERE workspace_id=:workspace AND key=ANY(:keys)")
                .param("workspace", workspace)
                .param("keys", keys.toArray(String[]::new))
                .query((row, _) -> Map.entry(row.getString("key"), LearningType.valueOf(row.getString("type"))))
                .list()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    public List<String> helpsWith(long workspace, long entry) {
        return jdbc.sql("""
                SELECT o.key FROM public.learning_link l
                JOIN public.learning_entry o ON o.id=l.to_id AND o.workspace_id=l.workspace_id
                WHERE l.workspace_id=:workspace AND l.from_id=:entry ORDER BY o.key
                """)
                .param("workspace", workspace)
                .param("entry", entry)
                .query((row, _) -> row.getString("key"))
                .list();
    }

    /** In order. */
    public List<String> helpedBy(long workspace, long entry) {
        return jdbc.sql("""
                SELECT o.key FROM public.learning_link l
                JOIN public.learning_entry o ON o.id=l.from_id AND o.workspace_id=l.workspace_id
                WHERE l.workspace_id=:workspace AND l.to_id=:entry ORDER BY l.position,o.key
                """)
                .param("workspace", workspace)
                .param("entry", entry)
                .query((row, _) -> row.getString("key"))
                .list();
    }

    /** Puts the entry last in what helps with each of these. A link that is there stays in its place. */
    public void add(long workspace, Entry from, Collection<String> targets) {
        jdbc.sql("""
                INSERT INTO public.learning_link(workspace_id,from_id,from_type,to_id,to_type,position)
                SELECT o.workspace_id,:from,:type,o.id,o.type,coalesce((SELECT max(l.position)+1
                    FROM public.learning_link l WHERE l.to_id=o.id AND l.workspace_id=o.workspace_id),0)
                FROM public.learning_entry o WHERE o.workspace_id=:workspace AND o.key=ANY(:keys)
                ON CONFLICT (to_id,from_id) DO NOTHING
                """)
                .param("workspace", workspace)
                .param("from", from.id())
                .param("type", from.type().name())
                .param("keys", targets.toArray(String[]::new))
                .update();
    }

    /** The entry {@code helper} helps with the entry {@code target}. */
    public record Help(String helper, String target) {}

    /** Puts each helper last in what helps with its target, in this order. A link that is there stays in its place. */
    public void addAll(long workspace, List<Help> helps) {
        jdbc.sql("""
                INSERT INTO public.learning_link(workspace_id,from_id,from_type,to_id,to_type,position)
                SELECT t.workspace_id,f.id,f.type,t.id,t.type,coalesce((SELECT max(l.position)+1
                    FROM public.learning_link l WHERE l.to_id=t.id AND l.workspace_id=t.workspace_id),0)
                    +row_number() OVER (PARTITION BY t.id ORDER BY h.place)-1
                FROM unnest(CAST(:helpers AS text[]),CAST(:targets AS text[])) WITH ORDINALITY AS h(helper,target,place)
                JOIN public.learning_entry f ON f.key=h.helper AND f.workspace_id=:workspace
                JOIN public.learning_entry t ON t.key=h.target AND t.workspace_id=:workspace
                ON CONFLICT (to_id,from_id) DO NOTHING
                """)
                .param("workspace", workspace)
                .param("helpers", helps.stream().map(Help::helper).toArray(String[]::new))
                .param("targets", helps.stream().map(Help::target).toArray(String[]::new))
                .update();
    }

    public void remove(long workspace, Entry from, Collection<String> targets) {
        jdbc.sql("""
                DELETE FROM public.learning_link l USING public.learning_entry o
                WHERE l.workspace_id=:workspace AND l.from_id=:from AND o.id=l.to_id
                  AND o.workspace_id=l.workspace_id AND o.key=ANY(:keys)
                """)
                .param("workspace", workspace)
                .param("from", from.id())
                .param("keys", targets.toArray(String[]::new))
                .update();
    }

    /** Replaces what helps with the entry by these, in this order. */
    public void setHelpedBy(long workspace, Entry to, List<String> keys) {
        jdbc.sql("DELETE FROM public.learning_link WHERE workspace_id=:workspace AND to_id=:to")
                .param("workspace", workspace)
                .param("to", to.id())
                .update();
        jdbc.sql("""
                INSERT INTO public.learning_link(workspace_id,from_id,from_type,to_id,to_type,position)
                SELECT o.workspace_id,o.id,o.type,:to,:type,k.place-1
                FROM unnest(CAST(:keys AS text[])) WITH ORDINALITY AS k(key,place)
                JOIN public.learning_entry o ON o.key=k.key AND o.workspace_id=:workspace
                """)
                .param("workspace", workspace)
                .param("to", to.id())
                .param("type", to.type().name())
                .param("keys", keys.toArray(String[]::new))
                .update();
    }
}
