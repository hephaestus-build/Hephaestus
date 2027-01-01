package de.tum.cit.aet.hephaestus.context.integrations.github.connections;

import de.tum.cit.aet.hephaestus.context.connections.integrations.VerifiedJson;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubInstallationTarget;
import java.util.Locale;

/** The actions of the GitHub events that change an App installation. An unknown action becomes {@code UNKNOWN}. */
public sealed interface GitHubInstallationAction {
    /** The action admitted for the stored installation subject, alongside its parsed content. */
    interface Delivery extends VerifiedJson, GitHubInstallationTarget {
        GitHubInstallationAction action();

        @Override
        default boolean renamed() {
            return action() == InstallationTarget.RENAMED;
        }
    }

    /** The action as the payload names it. */
    String value();

    enum Installation implements GitHubInstallationAction {
        CREATED,
        DELETED,
        SUSPEND,
        UNSUSPEND,
        NEW_PERMISSIONS_ACCEPTED,
        UNKNOWN;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static Installation fromString(String action) {
            if (action == null || action.isBlank()) return UNKNOWN;
            return switch (action.toLowerCase(Locale.ROOT)) {
                case "created" -> CREATED;
                case "deleted" -> DELETED;
                case "suspend" -> SUSPEND;
                case "unsuspend" -> UNSUSPEND;
                case "new_permissions_accepted" -> NEW_PERMISSIONS_ACCEPTED;
                default -> UNKNOWN;
            };
        }
    }

    enum InstallationRepositories implements GitHubInstallationAction {
        ADDED,
        REMOVED,
        UNKNOWN;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static InstallationRepositories fromString(String action) {
            if (action == null || action.isBlank()) return UNKNOWN;
            return switch (action.toLowerCase(Locale.ROOT)) {
                case "added" -> ADDED;
                case "removed" -> REMOVED;
                default -> UNKNOWN;
            };
        }
    }

    enum InstallationTarget implements GitHubInstallationAction {
        RENAMED,
        UNKNOWN;

        @Override
        public String value() {
            return name().toLowerCase(Locale.ROOT);
        }

        public static InstallationTarget fromString(String action) {
            if (action == null || action.isBlank()) return UNKNOWN;
            return switch (action.toLowerCase(Locale.ROOT)) {
                case "renamed" -> RENAMED;
                default -> UNKNOWN;
            };
        }
    }
}
