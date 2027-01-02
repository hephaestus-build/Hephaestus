package de.tum.cit.aet.hephaestus.context.integrations.slack.access.preferences;

import de.tum.cit.aet.hephaestus.organizations.workspaces.authority.spi.BindingGenerations;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** An optimistic precondition for an affirmative choice. Only the server's current guards authorize the write. */
final class SlackBindingRevision {
    private SlackBindingRevision() {}

    static String of(
            long workspaceId,
            long connectionId,
            BindingGenerations.ActiveBinding binding,
            long accountId,
            long accountGeneration,
            String primaryUser,
            List<String> connectedUsers) {
        // PostgreSQL text cannot contain a NUL. Keep the primary DM link distinct from the ordered opt-in set.
        String tuple = String.join(
                "\0",
                Long.toString(workspaceId),
                Long.toString(connectionId),
                binding.teamId(),
                Long.toString(binding.generation()),
                Long.toString(accountId),
                Long.toString(accountGeneration),
                primaryUser,
                String.join("\0", connectedUsers));
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(tuple.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    static void requireCurrent(@Nullable String submitted, String current) {
        if (!current.equals(submitted)) throw changed();
    }

    static ResponseStatusException changed() {
        return new ResponseStatusException(
                HttpStatus.CONFLICT, "Your Slack connection changed. Reload your preferences and try again.");
    }
}
