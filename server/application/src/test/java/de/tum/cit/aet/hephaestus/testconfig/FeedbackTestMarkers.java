package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import java.util.UUID;

public final class FeedbackTestMarkers {
    private static final String LANE = DeliveryKeys.copyLane(1, "github:123#31", 1, "package");

    private FeedbackTestMarkers() {}

    public static String copyMarker(UUID copyId) {
        return marker(copyId.toString(), "summary");
    }

    public static String marker(String label, String part) {
        return DeliveryKeys.workMarker(LANE, 1, key(label), part);
    }

    public static String key(String label) {
        return DeliveryKeys.key(DeliveryKeys.Kind.WORK, 1, label);
    }
}
