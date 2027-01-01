package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasedAddresses;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.security.KeyedHash;
import de.tum.cit.aet.hephaestus.platform.security.StoredSystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.LongFunction;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link ErasedAddresses} in {@code identity_restriction}. A row names its request only until the erasure is complete,
 * because the request leads from the hash to the person ({@link IdentityRestrictionService#release}).
 *
 * <p>Each call needs a transaction, because PostgreSQL learns the organization when one starts. A commit sync calls it with
 * none open.
 */
@Component
@Transactional
@RequiredArgsConstructor
@WorkspaceAgnostic("An erasure holds at a provider, whichever workspace reads its commits")
public class ErasedAddressHashes implements ErasedAddresses {
    /** The name of the HMAC key in {@code system_secret}. */
    static final String KEY_NAME = "erased-address";

    private final JdbcTemplate jdbc;
    private final StoredSystemSecrets secrets;

    @Override
    public boolean isErased(long serverId, String address) {
        return KeyedHash.find(secrets, KEY_NAME, message(address))
                .map(hash -> jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM identity_restriction WHERE server_id=? AND provider_user_key=?"
                                + " AND kind='ERASED_ADDRESS')",
                        Boolean.class,
                        serverId,
                        hash))
                .orElse(false);
    }

    @Override
    public Map<Long, Set<String>> beingErased(
            PersonScope person, LongFunction<? extends Collection<String>> candidates) {
        var kept = new TreeMap<Long, Set<String>>();
        for (PersonIdentity identity : person.identities()) {
            if (identity.teamId() != null) continue;
            jdbc.query(
                    "SELECT a.server_id,a.provider_user_key FROM identity_restriction e"
                            + " JOIN identity_restriction a ON a.active_request_id=e.active_request_id"
                            + " WHERE e.server_id=? AND e.provider_user_key=? AND e.provider_team_id=''"
                            + " AND e.kind='ERASED' AND a.kind='ERASED_ADDRESS'",
                    (RowCallbackHandler) row -> kept.computeIfAbsent(row.getLong(1), any -> new HashSet<>())
                            .add(row.getString(2)),
                    identity.serverId(),
                    identity.subject());
        }
        if (kept.isEmpty()) return Map.of();
        var hash = KeyedHash.function(secrets, KEY_NAME).orElse(null);
        if (hash == null) return Map.of();
        var found = new TreeMap<Long, Set<String>>();
        kept.forEach((provider, hashes) -> found.put(
                provider,
                candidates.apply(provider).stream()
                        .filter(address -> hashes.contains(hash.apply(message(address))))
                        .collect(Collectors.toSet())));
        return found;
    }

    @Override
    public void keep(long serverId, String address) {
        keep(serverId, address, null);
    }

    public void keep(long serverId, String address, @Nullable UUID request) {
        String hash = KeyedHash.of(secrets, KEY_NAME, message(address));
        jdbc.update(
                "INSERT INTO identity_restriction"
                        + "(id,server_id,provider_user_key,provider_team_id,kind,active_request_id)"
                        + " VALUES (?,?,?,'','ERASED_ADDRESS',CAST(? AS uuid))"
                        + " ON CONFLICT(server_id,provider_user_key,provider_team_id,kind) DO UPDATE"
                        + " SET active_request_id=EXCLUDED.active_request_id"
                        + " WHERE EXCLUDED.active_request_id IS NOT NULL",
                UUID.randomUUID(),
                serverId,
                hash,
                request);
    }

    private static String message(String address) {
        return "email\0" + address.strip().toLowerCase(Locale.ROOT);
    }
}
