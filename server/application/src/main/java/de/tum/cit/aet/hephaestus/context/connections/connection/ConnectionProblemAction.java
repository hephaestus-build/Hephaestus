package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.text.MessageFormat;
import java.util.Locale;
import java.util.ResourceBundle;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** What ends a {@link ConnectionProblemType}. Every surface shows the action that the server offers. */
@NamedInterface(name = "connection", propagate = false)
public enum ConnectionProblemAction {
    /** Store a new token on this connection. */
    REPLACE_TOKEN,
    /** Authorize again at the provider. */
    RECONNECT,
    RESTORE_AT_PROVIDER,
    /** Give the stored token the right to register webhooks. */
    GRANT_WEBHOOK_ACCESS,
    /** Only the operator of this server can fix it. */
    ASK_OPERATOR;

    private static final ResourceBundle MESSAGES = ResourceBundle.getBundle("messages", Locale.ENGLISH);

    /** The connection selects the action. The tool and the cause can make the instruction more specific. */
    public String repair(IntegrationKind tool, ConnectionProblemType cause) {
        String key = "connection.repair." + name();
        if (MESSAGES.containsKey(key + "." + cause.name())) key += "." + cause.name();
        if (MESSAGES.containsKey(key + "." + tool.name())) key += "." + tool.name();
        return new MessageFormat(MESSAGES.getString(key), Locale.ENGLISH).format(new Object[] {tool.displayName()});
    }

    /** Only while the tool has ended access and its data still waits for erasure. */
    @Nullable
    String repairAfterEnd(IntegrationKind tool, ConnectionProblemType cause) {
        String key = "connection.repair." + name() + "." + cause.name() + "." + tool.name() + ".ended";
        return MESSAGES.containsKey(key) ? MESSAGES.getString(key) : null;
    }
}
