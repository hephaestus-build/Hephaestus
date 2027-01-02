package de.tum.cit.aet.hephaestus.notifications.subscriptions;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.KeyedHash;
import de.tum.cit.aet.hephaestus.platform.security.StoredSystemSecrets;
import java.time.Instant;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** Open the key before accepting mail for delivery. The build profiles have no database. */
@Component
@ConditionalOnServerRole
@Profile("!specs & !cds-training")
class UnsubscribeTokens {
    private static final String KEY = "notification-unsubscribe";
    private final UnaryOperator<String> sign;

    UnsubscribeTokens(StoredSystemSecrets secrets) {
        secrets.verifyAllOpen();
        secrets.ensure(KEY, 32);
        sign = KeyedHash.function(secrets, KEY).orElseThrow();
    }

    String sign(UUID id, Instant since) {
        return sign.apply(id + "/" + since);
    }
}
