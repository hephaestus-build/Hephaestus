package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.TokenHolders.Holder;
import de.tum.cit.aet.hephaestus.context.connections.connection.TokenHolders.Token;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.platform.jobs.locks.ClusterLock;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Finds the connections that shared a token before {@link StoreCredential} refused that. They keep running, and each one
 * reports {@link ConnectionProblemType#CREDENTIAL_SHARED} until it is the only holder. The unique index leaves out a
 * connection with this report, because it cannot hold two rows with one token.
 *
 * <p>Only the server can read a credential, so it also fills in each digest that a migration or an older server left
 * out or behind.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class SharedTokens {
    private static final Duration WAIT = Duration.ofSeconds(30);

    private final TokenHolders tokens;
    private final ClusterLock locks;

    /**
     * Compares the tokens of all active connections of {@code kind} and reports or ends the problem on each. Hephaestus
     * must renew the tokens of this kind ({@link ConnectionConfig#renewsToken}).
     *
     * @return the ids of the connections that say now that nobody else holds their token. A caller renews no other
     *     token, because the renewal could end the token of a connection that nobody compared. A connection that could
     *     not be written is not among them, and neither is one that shares its token. A credential that the server
     *     cannot decrypt and never compared counts as no holder. The log names its workspace.
     */
    public Set<Long> compare(IntegrationKind kind) {
        // One comparison at a time: a slower one would store what it read before the faster one.
        return locks.call("shared-tokens-" + kind, WAIT, () -> compareAll(kind)).orElseGet(() -> {
            log.warn("Did not compare the tokens, because another comparison took too long: kind={}", kind);
            return Set.of();
        });
    }

    private Set<Long> compareAll(IntegrationKind kind) {
        List<Holder> holders = tokens.findActive(kind);
        Map<Token, Long> counts = holders.stream()
                .map(Holder::token)
                .collect(Collectors.groupingBy(Function.identity(), Collectors.counting()));
        Set<Long> onlyHolders = new HashSet<>();
        for (Holder holder : holders) {
            boolean shared = counts.getOrDefault(holder.token(), 0L) > 1;
            try {
                if (!holder.recorded() || holder.reported() != shared) tokens.record(holder, shared);
                if (!shared) onlyHolders.add(holder.fencingToken().connectionId());
            } catch (RuntimeException failure) {
                log.warn(
                        "Could not record whether a connection shares its token: workspaceId={}, error={}",
                        holder.workspaceId(),
                        failure.getClass().getSimpleName());
            }
        }
        return onlyHolders;
    }
}
