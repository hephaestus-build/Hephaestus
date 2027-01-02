package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * Whether a text is about a problem. A point counts as told only if the text is about it: it stands at the problem's
 * lines or names them, or it has a name of the problem. Only what no other open problem of the item shares counts.
 *
 * <p>The session runtime holds the reference: {@code placeOf}, {@code isAbout} and {@code tells} in
 * {@code runtime/src/mentoring/sessions/together/protocol.ts}.
 */
final class AboutText {
    private static final Pattern LINE = Pattern.compile(
            "(?:\\blines? |\\bL|:)(\\d+)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE | Pattern.UNICODE_CHARACTER_CLASS);

    private static final Pattern PATH = Pattern.compile(
            "(?<path>[\\w.@-]+(?:/[\\w.@-]+)+\\.[a-z]\\w*)(?:(?::|,? lines? )(?<line>\\d{1,9}))?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CODE = Pattern.compile("`(?<name>[^`\\s]+)`|\\b(?<call>\\w+)\\(\\)");
    /** A word that nobody writes by accident, such as {@code exportTrips} or {@code trip_id}. */
    private static final Pattern COMPOUND =
            Pattern.compile("[a-z][a-z0-9]*[A-Z]\\w*|[A-Z][a-z0-9]+[A-Z]\\w*|[A-Za-z0-9]+_\\w+");

    private AboutText() {}

    record Found(List<Where> where, List<String> names) {}

    /**
     * Where a finding is, from its quotes and its statement, and the names in its statement. Quoted code gives no
     * names: it also has the names of what it calls, and these are often the subject of another finding.
     *
     * @param quotes the places of the quotes from a file. In a description or a comment the lines count inside that
     *     text, so such a quote is no place
     */
    static Found placeOf(String statement, List<Where> quotes) {
        List<Where> where = new ArrayList<>(quotes);
        Matcher paths = PATH.matcher(statement);
        while (paths.find()) {
            String path = paths.group("path");
            String digits = paths.group("line");
            Integer line = digits == null ? null : Integer.valueOf(digits);
            if (where.stream()
                    .noneMatch(one -> one.path().equals(path) && (line == null || covers(one, path, line, null)))) {
                where.add(new Where(path, line, null));
            }
        }
        Set<String> names = new LinkedHashSet<>();
        Matcher code = CODE.matcher(statement);
        while (code.find()) {
            String quoted = code.group("name");
            String name = quoted == null ? code.group("call") : quoted;
            names.add(name.endsWith("()") ? name.substring(0, name.length() - 2) : name);
        }
        Matcher compound = COMPOUND.matcher(statement);
        while (compound.find()) {
            names.add(compound.group());
        }
        names.remove("");
        return new Found(where, List.copyOf(names));
    }

    enum About {
        YES,
        NO,
        /** The problem has no line and no name of its own, so no text can show it. */
        NOTHING_TO_COMPARE,
    }

    static About isAbout(Collection<Problem> problems, Problem problem, String text, @Nullable Where anchor) {
        List<Problem> others = problems.stream()
                .filter(other -> !other.id().equals(problem.id()) && other.state() == Problem.State.OPEN)
                .toList();
        List<String> marks = marksOf(problem).stream()
                .filter(mark ->
                        others.stream().noneMatch(other -> marksOf(other).contains(mark)))
                .toList();
        List<Where> places =
                problem.where().stream().filter(where -> isOwn(where, others)).toList();
        if (marks.isEmpty() && places.isEmpty()) {
            return About.NOTHING_TO_COMPARE;
        }
        boolean byMark = marks.stream()
                .anyMatch(mark -> hasWord(text, mark)
                        || (anchor != null && fileOf(anchor.path()).equals(mark)));
        return byMark || places.stream().anyMatch(where -> standsAt(where, text, anchor)) ? About.YES : About.NO;
    }

    /** The parts of a send that are about the problem of an entry. The claim to tell it holds only if there is one. */
    static List<String> tells(
            Collection<Problem> problems, @Nullable Problem problem, EntryKey key, ItemSends.Send send) {
        if (problem == null) {
            return List.of();
        }
        List<String> parts = new ArrayList<>();
        if (tells(problems, problem, key, send.text(), null, send.words())) {
            parts.add("summary");
        }
        for (int i = 0; i < send.notes().size(); i++) {
            ItemSends.Note note = send.notes().get(i);
            if (tells(problems, problem, key, note.text(), note.anchor(), send.words())) {
                parts.add("n" + i);
            }
        }
        return parts;
    }

    private static boolean tells(
            Collection<Problem> problems,
            Problem problem,
            EntryKey key,
            String text,
            @Nullable Where anchor,
            Map<EntryKey, String> words) {
        About about = isAbout(problems, problem, text, anchor);
        if (about != About.NOTHING_TO_COMPARE) {
            return about == About.YES;
        }
        // Nothing of the problem is its own: the sender names the words of the text that tell it.
        String own = words.getOrDefault(key, "").trim();
        boolean again = words.entrySet().stream()
                .anyMatch(other ->
                        !other.getKey().equals(key) && other.getValue().trim().equals(own));
        return !own.isEmpty() && !again && text.contains(own);
    }

    /** A place with a line that no other open problem has too. */
    private static boolean isOwn(Where where, List<Problem> others) {
        Integer line = where.line();
        if (line == null) {
            return false;
        }
        Integer end = where.end();
        return others.stream()
                .flatMap(other -> other.where().stream())
                .noneMatch(theirs -> covers(theirs, where.path(), line, end));
    }

    private static boolean standsAt(Where where, String text, @Nullable Where anchor) {
        boolean here = false;
        if (anchor != null && anchor.path().equals(where.path())) {
            here = true;
            Integer line = anchor.line();
            if (line != null && covers(where, where.path(), line, anchor.end())) {
                return true;
            }
        }
        if (!here && !hasWord(text, fileOf(where.path()))) {
            return false;
        }
        Matcher named = LINE.matcher(text);
        while (named.find()) {
            String digits = named.group(1);
            if (digits.length() <= 9 && covers(where, where.path(), Integer.parseInt(digits), null)) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> marksOf(Problem problem) {
        Set<String> marks = new LinkedHashSet<>();
        problem.where().forEach(where -> marks.add(fileOf(where.path())));
        marks.addAll(problem.names());
        return marks;
    }

    private static String fileOf(String path) {
        return path.substring(path.lastIndexOf('/') + 1);
    }

    private static boolean covers(Where where, String path, int from, @Nullable Integer to) {
        Integer line = where.line();
        if (line == null || !where.path().equals(path)) {
            return false;
        }
        Integer end = where.end();
        int last = end == null ? line : end;
        return from <= last && (to == null ? from : to) >= line;
    }

    /** A part of a longer word is not the word. */
    private static boolean hasWord(String text, String word) {
        return !word.isEmpty()
                && Pattern.compile("(?<![\\p{L}\\p{N}_])" + Pattern.quote(word) + "(?![\\p{L}\\p{N}_])")
                        .matcher(text)
                        .find();
    }
}
