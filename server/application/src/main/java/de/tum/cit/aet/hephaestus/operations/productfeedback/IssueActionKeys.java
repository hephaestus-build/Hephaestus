package de.tum.cit.aet.hephaestus.operations.productfeedback;

import java.util.UUID;

/** The action key and lane of a report's GitHub issue. */
final class IssueActionKeys {
    private static final String KEY_PREFIX = "issue:";
    private static final String LANE_PREFIX = "file_issue:";

    /**
     * Separates the issue number in the key of a private issue from before 1.0, whose own marker is not known. The key
     * then holds the report's id.
     */
    private static final char NUMBER = '#';

    private IssueActionKeys() {}

    static String key(UUID marker) {
        return KEY_PREFIX + marker;
    }

    static UUID marker(String key) {
        int number = key.indexOf(NUMBER);
        return UUID.fromString(key.substring(KEY_PREFIX.length(), number < 0 ? key.length() : number));
    }

    /** The lane of every GitHub write about one report that still exists. */
    static String lane(UUID report) {
        return LANE_PREFIX + report;
    }

    /** Each removal has its own lane, so an issue that GitHub does not let go holds back no other one. */
    static String removalLane(UUID report, String key) {
        return lane(report) + ":" + key.substring(KEY_PREFIX.length());
    }
}
