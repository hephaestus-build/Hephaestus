package de.tum.cit.aet.hephaestus.context.integrations.git.entities;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Use the same trailers to check for erased people and to record co-authors. */
public record CoAuthor(@Nullable String name, String email) {
    private static final Pattern TRAILER =
            Pattern.compile("(?im)^[ \\t]*co-authored-by[ \\t]*:[ \\t]*([^<\\r\\n]*)<([^<>\\r\\n]+)>");

    public static List<CoAuthor> from(@Nullable String text, @Nullable String authorEmail) {
        if (text == null) return List.of();
        var seen = new HashSet<String>();
        if (authorEmail != null) seen.add(authorEmail.toLowerCase(Locale.ROOT));
        var authors = new ArrayList<CoAuthor>();
        var trailer = TRAILER.matcher(text);
        while (trailer.find()) {
            String email = trailer.group(2).strip();
            if (email.isEmpty() || !seen.add(email.toLowerCase(Locale.ROOT))) continue;
            String name = trailer.group(1).strip();
            authors.add(new CoAuthor(name.isEmpty() ? null : name, email));
        }
        return authors;
    }
}
