package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalHttpReply;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.JournalPendingException;
import java.util.LinkedHashSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

/** Confirm the committed facts of this request before its controller returns success. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PrivacyJournalReply implements PrivacyJournalHttpReply {

    /** Enough for the deletion of a workspace with four live connections: two facts for each, and two of its own. */
    private static final int MAX_FACTS_PER_REPLY = 10;

    private static final ScopedValue<Reply> RESPONSE = ScopedValue.newInstance();

    private record Reply(LinkedHashSet<UUID> facts) {}

    private final ErasureJournal shipping;

    public static boolean isBound() {
        return RESPONSE.isBound();
    }

    public static void committed(UUID entryId) {
        if (RESPONSE.isBound()) RESPONSE.get().facts().add(entryId);
    }

    @Override
    public @Nullable Object invoke(Callable<@Nullable Object> handler) throws Exception {
        if (RESPONSE.isBound()) return handler.call();
        var reply = new Reply(new LinkedHashSet<>());
        @Nullable Object result = ScopedValue.where(RESPONSE, reply).call(handler::call);
        if (!(result instanceof ResponseEntity<?> response)
                || response.getStatusCode().is2xxSuccessful()) {
            confirm(reply);
        }
        return result;
    }

    private void confirm(Reply reply) {
        var facts = reply.facts().iterator();
        for (int shipped = 0; shipped < MAX_FACTS_PER_REPLY && facts.hasNext(); shipped++) {
            shipping.confirm(facts.next());
        }
        if (facts.hasNext()) throw new JournalPendingException();
    }
}
