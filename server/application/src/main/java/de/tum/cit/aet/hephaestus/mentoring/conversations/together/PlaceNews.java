package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Posted;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Told;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * What one conversation of a place has not heard. Each thread is a conversation of its own, so a question hears the new
 * messages of its thread in full, those that everybody sees in full, and one line about every other thread. What came
 * after the question is news for the next one.
 *
 * @param here the thread of the question, without the question. A new conversation also hears what Hephaestus said
 *     there. Later it remembers its own words
 * @param read what the conversation has heard after this
 * @param items all work that these messages belong to
 * @param more whether older messages were left out
 * @param fromTop whether the question itself stands where everybody sees it
 * @param told every message that a line here shows. A session asks later whether they still stand
 */
public record PlaceNews(
        List<Line> here,
        List<Line> top,
        List<Other> others,
        String read,
        Set<String> items,
        boolean more,
        boolean fromTop,
        List<Heard> told) {
    private static final int MESSAGES = 60;
    private static final int THREADS = 20;
    private static final int CHARACTERS = 24_000;
    private static final int MESSAGE = 4_000;
    private static final int LINE = 240;
    private static final Comparator<Posted> ORDER =
            Comparator.comparing(Posted::at).thenComparing(Posted::id);

    /**
     * @param by the name of the writer
     * @param nameless the writer whom the tool gives no name. Hephaestus has neither
     */
    public record Line(@Nullable String by, @Nullable PersonIdentity nameless, Instant at, String text) {}

    public record Heard(Told message, @Nullable PersonIdentity nameless) {}

    /** The people who have no name here. The session gives each of them a number that stays. */
    public Set<PersonIdentity> nameless() {
        return told.stream().map(Heard::nameless).filter(Objects::nonNull).collect(Collectors.toSet());
    }

    /**
     * @param messages how many new messages the thread has. Only the last one is shown
     * @param first what the thread is about
     */
    public record Other(String thread, String item, int messages, Line first, Line last) {}

    /** How a message is found again in the order. Two messages can have one time. */
    private static String position(Posted message) {
        return message.at() + "|" + message.id();
    }

    private static boolean after(Posted message, String since) {
        int split = since.indexOf('|');
        if (split < 0) throw new IllegalArgumentException("invalid");
        int order = message.at().compareTo(Instant.parse(since.substring(0, split)));
        return order > 0 || (order == 0 && message.id().compareTo(since.substring(split + 1)) > 0);
    }

    /**
     * @param account what the tool calls Hephaestus
     * @param onItem whether the question is a comment on the item itself, which opens no thread
     * @param since what the conversation has heard; empty for a new one
     */
    public static PlaceNews of(
            List<Posted> messages,
            String account,
            String thread,
            boolean onItem,
            String question,
            Optional<String> since) {
        var asked = messages.stream()
                .filter(message ->
                        message.thread().equals(thread) && message.id().equals(question))
                .findFirst();
        var all = messages.stream()
                .filter(message -> !message.resolved())
                .filter(message ->
                        asked.filter(last -> ORDER.compare(message, last) > 0).isEmpty())
                .sorted(ORDER)
                .toList();
        var firsts = new HashMap<String, Posted>();
        all.forEach(message -> firsts.putIfAbsent(message.thread(), message));
        var here = new ArrayList<Posted>();
        var top = new ArrayList<Posted>();
        var others = new LinkedHashMap<String, List<Posted>>();
        for (var message : all) {
            if (since.filter(heard -> !after(message, heard)).isPresent()
                    || asked.filter(message::equals).isPresent()) continue;
            boolean same = message.thread().equals(thread);
            if (same && since.isPresent() && message.writer().subject().equals(account)) continue;
            if (same || (onItem && message.top())) here.add(message);
            else if (message.top()) top.add(message);
            else
                others.computeIfAbsent(message.thread(), _ -> new ArrayList<>()).add(message);
        }
        var items = new LinkedHashSet<String>();
        var shownHere = newest(here);
        var shownTop = newest(top);
        var shownOthers = others.entrySet().stream()
                .sorted(Map.Entry.comparingByValue(Comparator.comparing(List::getLast, ORDER.reversed())))
                .limit(THREADS)
                .toList();
        shownHere.forEach(message -> items.add(message.item()));
        shownTop.forEach(message -> items.add(message.item()));
        shownOthers.forEach(other -> {
            items.add(other.getValue().getLast().item());
            items.add(Objects.requireNonNull(firsts.get(other.getKey())).item());
        });
        var told = new LinkedHashSet<Heard>();
        shownHere.forEach(message -> told.add(heard(message, account, MESSAGE)));
        shownTop.forEach(message -> told.add(heard(message, account, MESSAGE)));
        shownOthers.forEach(other -> {
            told.add(heard(Objects.requireNonNull(firsts.get(other.getKey())), account, LINE));
            told.add(heard(other.getValue().getLast(), account, LINE));
        });
        return new PlaceNews(
                lines(shownHere, account),
                lines(shownTop, account),
                shownOthers.stream()
                        .map(other -> new Other(
                                other.getKey(),
                                other.getValue().getLast().item(),
                                other.getValue().size(),
                                line(Objects.requireNonNull(firsts.get(other.getKey())), account, LINE),
                                line(other.getValue().getLast(), account, LINE)))
                        .toList(),
                all.isEmpty()
                                || since.filter(heard -> !after(all.getLast(), heard))
                                        .isPresent()
                        ? since.orElse("")
                        : position(all.getLast()),
                items,
                shownHere.size() < here.size() || shownTop.size() < top.size() || shownOthers.size() < others.size(),
                asked.filter(Posted::top).isPresent(),
                List.copyOf(told));
    }

    private static List<Posted> newest(List<Posted> messages) {
        int from = messages.size();
        int room = CHARACTERS;
        while (from > 0 && messages.size() - from < MESSAGES) {
            room -= Math.min(MESSAGE, messages.get(from - 1).text().length());
            if (room < 0) break;
            from--;
        }
        return messages.subList(from, messages.size());
    }

    private static boolean named(Posted message) {
        return message.name() != null && !message.name().isBlank();
    }

    private static @Nullable PersonIdentity nameless(Posted message, String account) {
        return named(message) || message.writer().subject().equals(account) ? null : message.writer();
    }

    private static Heard heard(Posted message, String account, int room) {
        return new Heard(Told.of(message, room), nameless(message, account));
    }

    private static List<Line> lines(List<Posted> messages, String account) {
        return messages.stream().map(message -> line(message, account, MESSAGE)).toList();
    }

    private static Line line(Posted message, String account, int room) {
        boolean named = named(message) && !message.writer().subject().equals(account);
        return new Line(named ? message.name() : null, nameless(message, account), message.at(), message.start(room));
    }
}
