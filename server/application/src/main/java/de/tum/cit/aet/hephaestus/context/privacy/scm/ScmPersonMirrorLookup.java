package de.tum.cit.aet.hephaestus.context.privacy.scm;

import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ProviderLogin;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ProviderPersonLookup;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;

@Repository
@RequiredArgsConstructor
public class ScmPersonMirrorLookup implements ProviderPersonLookup {
    private final ProviderUserRepository users;
    private final JdbcTemplate jdbc;

    @Override
    public List<Long> mirrorIds(PersonIdentity identity) {
        return jdbc.query(
                """
                SELECT u.id FROM provider_user u JOIN integration_server_view p ON p.id=u.server_id
                WHERE u.server_id=? AND u.provider_user_key=?
                  AND (u.provider_team_id=COALESCE(?,'') OR (p.type='OUTLINE' AND CAST(? AS text) IS NULL))
                ORDER BY u.id
                """,
                (rs, row) -> rs.getLong(1),
                identity.serverId(),
                identity.subject(),
                identity.teamId(),
                identity.teamId());
    }

    /** Leaves out the stand-ins of an erasure and of {@link ProviderUserRepository#freeLoginConflicts}. */
    @Override
    public Optional<String> shownLogin(PersonIdentity identity) {
        return users.findByServerIdAndProviderUserKeyAndProviderTeamId(
                        identity.serverId(), identity.subject(), Objects.requireNonNullElse(identity.teamId(), ""))
                .filter(user -> !("RENAMED_" + user.getId()).equals(user.getLogin()))
                .map(ProviderUser::getLogin)
                .filter(login -> !login.startsWith(ScmPersonDataCatalog.ERASED_LOGIN));
    }

    @Override
    public List<ProviderLogin> logins(Collection<Long> mirrorIds) {
        return mirrorIds.isEmpty() ? List.of() : users.findProviderLogins(mirrorIds);
    }

    @Override
    public List<String> names(Collection<Long> mirrorIds) {
        if (mirrorIds.isEmpty()) return List.of();
        // A review reads a committer's name as Git records it, and that can differ from the profile.
        return jdbc.query(
                """
                SELECT DISTINCT BTRIM(stored.name) FROM provider_user u
                LEFT JOIN git.actor_account l ON l.user_id=u.id AND l.until IS NULL
                LEFT JOIN git.actor c ON c.id=l.actor_id
                CROSS JOIN LATERAL (VALUES (u.login), (u.name), (c.name)) stored(name)
                WHERE u.id=ANY(?) AND BTRIM(stored.name)<>''
                """,
                (rs, row) -> Objects.requireNonNull(rs.getString(1)),
                new SqlArrayValue("bigint", mirrorIds.toArray()));
    }
}
