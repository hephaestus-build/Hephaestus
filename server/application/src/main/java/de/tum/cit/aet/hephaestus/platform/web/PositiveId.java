package de.tum.cit.aet.hephaestus.platform.web;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;

public final class PositiveId {
    private PositiveId() {}

    public static long parse(String value) {
        try {
            long id = Long.parseLong(value);
            if (id > 0 && value.equals(Long.toString(id))) return id;
        } catch (NumberFormatException ignored) {
            // Report malformed and out-of-range values in the same form.
        }
        throw new InvalidInputException("Use a positive identifier.");
    }
}
