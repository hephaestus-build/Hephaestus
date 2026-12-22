package de.tum.cit.aet.hephaestus.connections.scm.github;

import java.util.Locale;
import org.springframework.modulith.NamedInterface;

/** The actions of the GitHub events that change an App installation. An unknown action becomes {@code UNKNOWN}. */
@NamedInterface(name = "api", propagate = false)
public sealed interface GitHubInstallationAction {
    /** The action as the payload names it. */
    String value();

    @NamedInterface(name = "api", propagate = false)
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

    @NamedInterface(name = "api", propagate = false)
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

    @NamedInterface(name = "api", propagate = false)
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
