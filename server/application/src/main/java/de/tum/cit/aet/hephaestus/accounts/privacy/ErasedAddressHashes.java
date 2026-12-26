package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasedAddresses;
import de.tum.cit.aet.hephaestus.platform.security.KeyedHash;
import de.tum.cit.aet.hephaestus.platform.security.StoredSystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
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
    public Set<String> beingErased(long providerId, Collection<String> addresses) {
        var kept = new HashSet<>(jdbc.queryForList(
                "SELECT provider_user_key FROM identity_restriction WHERE provider_id=? AND kind='ERASED_ADDRESS'"
                        + " AND active_request_id IS NOT NULL",
                String.class,
                providerId));
        if (kept.isEmpty()) return Set.of();
        return KeyedHash.function(secrets, KEY_NAME)
                .map(hash -> addresses.stream()
                        .filter(address -> kept.contains(hash.apply(message(address))))
                        .collect(Collectors.toSet()))
                .orElse(Set.of());
    }

    @Override
    public void keep(long providerId, String address) {
        keep(providerId, address, null);
    }

    /** As {@link #keep(long, String)}, for the erasure that owns the hash until it completes. */
    void keep(long providerId, String address, @Nullable UUID request) {
        String hash = KeyedHash.of(secrets, KEY_NAME, message(address));
        var providers = new ArrayList<>(IdentityRestrictionService.equivalentProviders(jdbc, providerId));
        providers.add(providerId);
        providers.sort(null);
        for (long provider : providers)
            jdbc.update(
                    "INSERT INTO identity_restriction"
                            + "(id,provider_id,provider_user_key,provider_team_id,kind,active_request_id)"
                            + " VALUES (?,?,?,'','ERASED_ADDRESS',CAST(? AS uuid))"
                            + " ON CONFLICT(provider_id,provider_user_key,provider_team_id,kind) DO UPDATE"
                            + " SET active_request_id=EXCLUDED.active_request_id"
                            + " WHERE EXCLUDED.active_request_id IS NOT NULL",
                    UUID.randomUUID(),
                    provider,
                    hash,
                    request);
    }

    private static String message(String address) {
        return "email\0" + address.strip().toLowerCase(Locale.ROOT);
    }
}
