package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.platform.web.OpenWireCode;
import java.util.List;
import org.springframework.modulith.NamedInterface;

/**
 * What the disconnect of one integration means for its data, in categories that an admin understands. The code that
 * erases declares its part ({@code ConnectionDataErasure}), so the person who confirms a disconnect reads what that code
 * does. An integration test for each tool compares {@link #erased} and {@link #kept} with the tables that a real
 * disconnect changes.
 *
 * @param erased what Hephaestus erases, in the order in which an admin reads it
 * @param kept what a person could expect to lose and does not
 * @param atProvider what Hephaestus does not do and the admin must do at the provider
 */
@NamedInterface(name = "provider", propagate = false)
public record DisconnectEffects(List<Erased> erased, List<Kept> kept, List<ProviderStep> atProvider) {

    @OpenWireCode
    @NamedInterface(name = "provider", propagate = false)
    public enum Erased {
        /** The synced copy of issues, reviews, comments, commits and labels, with the copies kept for reviews. */
        WORK,
        /** Which repositories the workspace follows, and who can read them. */
        REPOSITORIES,
        /** The teams and members of the provider's organization, with their settings in the workspace. */
        TEAMS,
        /** The workspace's activity history. */
        ACTIVITY,
        /** The stored messages and threads of monitored channels. */
        MESSAGES,
        /** Which channels the workspace monitors, and that they are active. */
        CHANNELS,
        /** What people wrote to Hephaestus at the provider, and its replies there. */
        DIRECT_MESSAGES,
        /** Each person's permission to use their personal context at the provider. */
        CONTEXT_PERMISSIONS,
        /** The mirrored documents. */
        DOCUMENTS,
        /** Which collections the workspace mirrors. */
        COLLECTIONS,
        /** The results of practice reviews whose subject is this data. */
        PRACTICE_RESULTS,
        /** The feedback and the practice advice written from those results. */
        FEEDBACK,
        /** The answers in Hephaestus that used the erased data. */
        ANSWERS
    }

    @OpenWireCode
    @NamedInterface(name = "provider", propagate = false)
    public enum Kept {
        /** What is stored at the provider, also what Hephaestus posted there. */
        PROVIDER_CONTENT,
        /** The workspace with its members and practices. */
        WORKSPACE,
        /** Every other conversation with Hephaestus. */
        CONVERSATIONS,
        /** Each person's choice about the use of their messages. */
        MESSAGE_CHOICES,
        /** Who activated, paused or removed a channel, and when. */
        CHANNEL_HISTORY,
        /** The results and feedback about work of another tool, also where they quote the erased data. */
        OTHER_RESULTS,
        /** That a review ran, without its results. */
        REVIEW_RECORDS,
        /** The sync runs and changes of the connection. */
        CONNECTION_HISTORY,
        /** Synced work that another workspace of the instance also uses. */
        SHARED_WORK
    }

    @OpenWireCode
    public enum ProviderStep {
        REVOKE_ACCESS_TOKEN,
        REVOKE_API_KEY,
        REMOVE_APP
    }

    public DisconnectEffects {
        erased = List.copyOf(erased);
        kept = List.copyOf(kept);
        atProvider = List.copyOf(atProvider);
    }
}
