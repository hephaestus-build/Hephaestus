package de.tum.cit.aet.hephaestus.accounts.identities.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.VisiblePlace;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/** Text destinations can expand a reference using only the facts admitted for this reader. */
public final class ProviderText {
    private ProviderText() {}

    public enum Detail {
        MARK,
        NUMBER,
        SHORT,
        NAMED,
        PLACED,
        RICH
    }

    private record Key(String source, String kind, String id) {}

    /** Repeated mentions of one object are not collisions. Never use an opaque key as a display name. */
    public static List<String> list(List<ProviderReference> references, Detail detail) {
        var first = new HashMap<String, Key>();
        var ambiguous = new HashSet<String>();
        for (var reference : references) {
            if (!(reference instanceof Visible item)) continue;
            var text = write(item, detail);
            var key = new Key(item.origin().sourceKey(), item.kind(), item.id());
            var prior = first.putIfAbsent(text, key);
            if (prior != null && !prior.equals(key)) ambiguous.add(text);
        }
        return references.stream()
                .map(reference -> {
                    String text = write(reference, detail);
                    return ambiguous.contains(text) && detail != Detail.PLACED && detail != Detail.RICH
                            ? write(reference, Detail.PLACED)
                            : text;
                })
                .toList();
    }

    public static String write(ProviderReference reference, Detail detail) {
        if (!(reference instanceof Visible item)) return "Unavailable work";
        String noun = item.noun().one();
        String label = item.nativeLabel();
        String title = item.title();
        String number = label == null ? Objects.requireNonNullElse(title, noun) : label;
        String named = label != null && title != null && !label.equals(title) ? title + " " + label : number;
        String location = item.place() instanceof VisiblePlace place
                ? (place.path() == null ? place.title() : place.path())
                : null;
        String text = switch (detail) {
            case MARK -> item.state() == null ? noun : item.state().name();
            case NUMBER -> number;
            case SHORT ->
                location != null && label != null ? location + label : Objects.requireNonNullElse(item.path(), number);
            case NAMED -> named;
            case PLACED, RICH -> placed(item, named, location, detail == Detail.RICH);
        };
        return "REMOVED".equals(item.availability()) ? text + " (removed)" : text;
    }

    private static String placed(Visible item, String named, @Nullable String location, boolean rich) {
        var parts = new ArrayList<String>();
        parts.add(named);
        if (location != null) parts.add(location);
        if (item.path() != null && !item.path().equals(named)) parts.add(item.path());
        if (!item.origin().name().equals(named)) parts.add(item.origin().name());
        if (item.origin().host() != null) parts.add(item.origin().host());
        if (rich) {
            var state = item.state();
            if (state != null) {
                parts.add(state.name());
                if (state.observedAt() != null) parts.add(state.observedAt().toString());
            }
            if (item.traits() != null) item.traits().forEach(trait -> parts.add(trait.name()));
        }
        return String.join(", ", parts);
    }
}
