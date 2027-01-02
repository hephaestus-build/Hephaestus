package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import java.util.Locale;
import java.util.UUID;

/** One line of an item's feedback plan: one problem, told to one person ({@link People}) in one place. */
public record EntryKey(UUID problem, String person, Place place) {
    /** The form that a session and a piece of news use: {@code <problem>|<person>|<place>}. */
    public String text() {
        return problem + "|" + person + "|" + place.name().toLowerCase(Locale.ROOT);
    }

    /** @throws IllegalArgumentException if the text does not name a problem, a person and a place */
    public static EntryKey parse(String text) {
        String[] parts = text.split("\\|", -1);
        if (parts.length != 3) {
            throw new IllegalArgumentException("A plan entry names a problem, a person and a place.");
        }
        return new EntryKey(UUID.fromString(parts[0]), parts[1], Place.valueOf(parts[2].toUpperCase(Locale.ROOT)));
    }
}
