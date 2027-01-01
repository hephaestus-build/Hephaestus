package de.tum.cit.aet.hephaestus.context.entities.items.scm.privacy;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ProviderLogin;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ProviderPersonLookup;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

@Repository
@RequiredArgsConstructor
public class ScmPersonMirrorLookup implements ProviderPersonLookup {
    private final UserRepository users;
    private final JdbcTemplate jdbc;

    @Override
    public Set<String> providerTypes() {
        return Set.of("GITHUB", "GITLAB");
    }

    @Override
    public List<Long> mirrorIds(PersonIdentity identity) {
        return find(identity).map(User::getId).stream().toList();
    }

    /** Leaves out the stand-ins of an erasure and of {@link UserRepository#freeLoginConflicts}. */
    @Override
    public Optional<String> shownLogin(PersonIdentity identity) {
        return find(identity)
                .filter(user -> !user.getLogin().equals("RENAMED_" + user.getId()))
                .map(User::getLogin)
                .filter(login -> !login.startsWith(ScmPersonDataCatalog.ERASED_LOGIN));
    }

    private Optional<User> find(PersonIdentity identity) {
        long nativeId;
        try {
            nativeId = Long.parseLong(identity.subject());
            if (nativeId <= 0 || !Long.toString(nativeId).equals(identity.subject())) throw new NumberFormatException();
        } catch (NumberFormatException e) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "An SCM identity requires a canonical native numeric user id", e);
        }
        return users.findByNativeIdAndServerId(nativeId, identity.serverId());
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
                SELECT DISTINCT BTRIM(stored.name) FROM "user" u
                LEFT JOIN commit_contributor c ON c.user_id=u.id
                CROSS JOIN LATERAL (VALUES (u.login), (u.name), (c.name)) stored(name)
                WHERE u.id=ANY(?) AND BTRIM(stored.name)<>''
                """,
                (rs, row) -> Objects.requireNonNull(rs.getString(1)),
                new SqlArrayValue("bigint", mirrorIds.toArray()));
    }
}
