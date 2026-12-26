package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasedAddresses;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.security.KeyedHash;
import de.tum.cit.aet.hephaestus.platform.security.StoredSystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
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

/**
 * {@link ErasedAddresses} in {@code identity_restriction}. A row names its request only until the erasure is complete,
 * because the request leads from the hash to the person ({@link IdentityRestrictionService#release}).
 */
@Component
@RequiredArgsConstructor
@WorkspaceAgnostic("An erasure holds at a provider, whichever workspace reads its commits")
class ErasedAddressHashes implements ErasedAddresses {
    /** The name of the HMAC key in {@code system_secret}. */
    static final String KEY_NAME = "erased-address";

    private final JdbcTemplate jdbc;
    private final StoredSystemSecrets secrets;

    @Override
    public boolean isErased(long providerId, String address) {
        return KeyedHash.find(secrets, KEY_NAME, message(address))
                .map(hash -> jdbc.queryForObject(
                        "SELECT EXISTS(SELECT 1 FROM identity_restriction WHERE provider_id=? AND provider_user_key=?"
                                + " AND kind='ERASED_ADDRESS')",
                        Boolean.class,
                        providerId,
                        hash))
                .orElse(false);
    }

    @Override
    public Map<Long, Set<String>> beingErased(
            PersonScope person, LongFunction<? extends Collection<String>> candidates) {
        var kept = new TreeMap<Long, Set<String>>();
        for (PersonIdentity identity : person.identities()) {
            // The scope can hold the person's identity at another address of a team, which another erasure can own.
            if (identity.teamId() != null) continue;
            jdbc.query(
                    "SELECT a.provider_id,a.provider_user_key FROM identity_restriction e"
                            + " JOIN identity_restriction a ON a.active_request_id=e.active_request_id"
                            + " WHERE e.provider_id=? AND e.provider_user_key=? AND e.provider_team_id=''"
                            + " AND e.kind='ERASED' AND a.kind='ERASED_ADDRESS'",
                    (RowCallbackHandler) row -> kept.computeIfAbsent(row.getLong(1), any -> new HashSet<>())
                            .add(row.getString(2)),
                    identity.providerId(),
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
    public void keep(long providerId, String address) {
        keep(providerId, address, null);
    }

    /**
     * As {@link #keep(long, String)}, for the erasure that owns the hash until it completes. At another row of the same
     * provider, the hash can belong to the erasure of somebody whose address is stored there. That one keeps it.
     */
    void keep(long providerId, String address, @Nullable UUID request) {
        String hash = KeyedHash.of(secrets, KEY_NAME, message(address));
        for (long provider : rowsOfSameProvider(providerId))
            jdbc.update(
                    "INSERT INTO identity_restriction"
                            + "(id,provider_id,provider_user_key,provider_team_id,kind,active_request_id)"
                            + " VALUES (?,?,?,'','ERASED_ADDRESS',CAST(? AS uuid))"
                            + " ON CONFLICT(provider_id,provider_user_key,provider_team_id,kind) DO UPDATE"
                            + " SET active_request_id=EXCLUDED.active_request_id"
                            + " WHERE EXCLUDED.active_request_id IS NOT NULL"
                            + " AND (identity_restriction.active_request_id IS NULL OR ?)",
                    UUID.randomUUID(),
                    provider,
                    hash,
                    request,
                    provider == providerId);
    }

    @Override
    public List<Long> rowsOfSameProvider(long providerId) {
        var rows = new ArrayList<>(IdentityRestrictionService.equivalentProviders(jdbc, providerId));
        rows.add(providerId);
        rows.sort(null);
        return rows;
    }

    private static String message(String address) {
        return "email\0" + address.strip().toLowerCase(Locale.ROOT);
    }
}
