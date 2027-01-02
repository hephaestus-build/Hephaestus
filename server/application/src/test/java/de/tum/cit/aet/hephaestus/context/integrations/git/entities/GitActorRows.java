package de.tum.cit.aet.hephaestus.context.integrations.git.entities;

import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

public record GitActorRows(JdbcTemplate jdbc) {
    public long add(long commit, String role, @Nullable Long user, String name, String email) {
        long actor = Objects.requireNonNull(jdbc.queryForObject("""
                INSERT INTO git.actor(repository_id,server_id,name,email)
                SELECT r.id,r.server_id,?,? FROM git.commit c JOIN git.repository r ON r.id=c.repository_id
                WHERE c.id=?
                ON CONFLICT (repository_id,email,name) WHERE email <> '' DO UPDATE SET name=excluded.name RETURNING id
                """, Long.class, name, email, commit));
        act(actor, commit, role);
        if (user != null && account(commit, role) == null) link(commit, role, user);
        return actor;
    }

    /** A person that the repository knows already acts in the commit. */
    public void act(long actor, long commit, String role) {
        jdbc.update("""
                INSERT INTO git.commit_actor(repository_id,commit_id,actor_id,role,ordinal)
                SELECT repository_id,id,?,?,0 FROM git.commit WHERE id=?
                """, actor, role, commit);
    }

    public void unlink(long commit, String role) {
        jdbc.update("""
                DELETE FROM git.actor_account WHERE actor_id IN
                    (SELECT actor_id FROM git.commit_actor WHERE commit_id=? AND role=?)
                """, commit, role);
    }

    public void erase(long commit, String role) {
        unlink(commit, role);
        jdbc.update("""
                UPDATE git.actor SET name=null,email=null,erased=true WHERE id IN
                    (SELECT actor_id FROM git.commit_actor WHERE commit_id=? AND role=?)
                """, commit, role);
    }

    public void link(long commit, String role, long user) {
        jdbc.update("""
                INSERT INTO git.actor_account(actor_id,server_id,user_id,source,since)
                SELECT ca.actor_id, a.server_id, ?, 'HOST', now()
                FROM git.commit_actor ca JOIN git.actor a ON a.id=ca.actor_id WHERE ca.commit_id=? AND ca.role=?
                """, user, commit, role);
    }

    public void address(long commit, String role, String email) {
        jdbc.update("""
                UPDATE git.actor SET email=? WHERE id IN (SELECT actor_id FROM git.commit_actor WHERE commit_id=? AND role=?)
                """, email, commit, role);
    }

    public @Nullable Long account(long commit, String role) {
        return jdbc.queryForObject("""
                SELECT l.user_id FROM git.commit_actor ca LEFT JOIN git.actor_account l ON l.actor_id=ca.actor_id AND l.until IS NULL
                WHERE ca.commit_id=? AND ca.role=?
                """, Long.class, commit, role);
    }

    public String marksOf(long commit) {
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT concat_ws(' ', c.text_erased::text,
                        coalesce(bool_or(a.erased) FILTER (WHERE ca.role='AUTHOR'), false)::text,
                        coalesce(bool_or(a.erased) FILTER (WHERE ca.role='COMMITTER'), false)::text)
                FROM git.commit c LEFT JOIN git.commit_actor ca ON ca.commit_id=c.id
                LEFT JOIN git.actor a ON a.id=ca.actor_id WHERE c.id=? GROUP BY c.id
                """, String.class, commit));
    }

    public List<String> emailsOf(long commit) {
        return jdbc.query("""
                SELECT a.email FROM git.commit_actor ca JOIN git.actor a ON a.id=ca.actor_id
                WHERE ca.commit_id=? AND a.email IS NOT NULL
                """, (row, index) -> Objects.requireNonNull(row.getString(1)), commit);
    }
}
