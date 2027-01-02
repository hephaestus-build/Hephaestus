package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Change;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.WritePermit;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Subject;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpMethod;

public final class GitLabNotes {
    private GitLabNotes() {}

    private static final Duration TIMEOUT = Duration.ofSeconds(30);
    public static final Read<Subject, List<Discussion>> DISCUSSIONS = new Read<>("gitlab.discussions");
    public static final Read<OnNote, List<Award>> AWARDS = new Read<>("gitlab.awards");
    public static final Change<Write, Optional<Location>> COMMENT = new Change<>("gitlab.comment");
    public static final Change<Write, Optional<Location>> REPLY = new Change<>("gitlab.reply");
    public static final Change<Write, Optional<Location>> EDIT = new Change<>("gitlab.edit");
    public static final Change<Write, Optional<Location>> REACT = new Change<>("gitlab.react");
    public static final Change<Write, Optional<Location>> REMOVE = new Change<>("gitlab.remove");
    /** The answer says whether GitLab confirmed the new state. */
    public static final Change<Resolution, Boolean> RESOLVE = new Change<>("gitlab.resolve");

    public static final Change<Resolution, Boolean> REOPEN = new Change<>("gitlab.reopen");

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Author(long id, @Nullable Boolean bot) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Note(
            long id,
            Author author,
            @Nullable String body,
            boolean internal,
            boolean system,
            @JsonProperty("noteable_id") long noteableId,
            @JsonProperty("created_at") @Nullable Instant createdAt,
            @Nullable Boolean resolvable,
            @Nullable Boolean resolved,
            @JsonProperty("resolved_by") @Nullable Author resolvedBy,
            @Nullable Place position) {
        public Note(
                long id,
                Author author,
                @Nullable String body,
                boolean internal,
                boolean system,
                long noteableId,
                @Nullable Instant createdAt) {
            this(id, author, body, internal, system, noteableId, createdAt, null, null, null, null);
        }

        public boolean by(String account) {
            return author != null && account.equals(Long.toString(author.id()));
        }

        public Location location(String discussion) {
            return new Location("note:" + id, discussion);
        }

        @Override
        public String toString() {
            return "GitLab note " + id;
        }
    }

    /**
     * Where a note stands in the change. GitLab moves it to the newest commit for as long as the line is still there.
     *
     * @param oldLine null for a line that the change added
     * @param newLine null for a line that the change removed
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Place(
            @JsonProperty("head_sha") @Nullable String head,
            @JsonProperty("old_path") @Nullable String oldPath,
            @JsonProperty("new_path") @Nullable String newPath,
            @JsonProperty("old_line") @Nullable Integer oldLine,
            @JsonProperty("new_line") @Nullable Integer newLine,
            @JsonProperty("line_range") @Nullable Range range) {
        @Override
        public String toString() {
            return "GitLab place";
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Range(@Nullable End start) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record End(
            @JsonProperty("old_line") @Nullable Integer oldLine,
            @JsonProperty("new_line") @Nullable Integer newLine) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Discussion(String id, List<Note> notes) {
        public Discussion {
            requireDiscussion(id);
            notes = List.copyOf(notes);
        }

        public boolean visible(long nativeId) {
            return !notes.isEmpty()
                    && notes.stream()
                            .allMatch(n -> n.id() > 0
                                    && !n.internal()
                                    && !n.system()
                                    && n.noteableId() == nativeId
                                    && n.author() != null
                                    && n.author().id() > 0);
        }

        private List<Note> resolvable() {
            return notes.stream()
                    .filter(n -> Boolean.TRUE.equals(n.resolvable()))
                    .toList();
        }

        /** Empty for a discussion that GitLab cannot resolve, such as one on an issue. */
        public Optional<Boolean> resolved() {
            var notes = resolvable();
            return notes.isEmpty()
                    ? Optional.empty()
                    : Optional.of(notes.stream().allMatch(n -> Boolean.TRUE.equals(n.resolved())));
        }

        public boolean resolvedBy(String account) {
            return resolvable().stream()
                    .allMatch(n -> n.resolvedBy() != null
                            && account.equals(Long.toString(n.resolvedBy().id())));
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Award(long id, String name, Author user) {
        public Location location(String note) {
            return new Location("award:" + id, note);
        }
    }

    public record OnNote(Subject subject, String note) {
        String path() {
            return subject.path() + "/notes/" + number(note, "note:") + "/award_emoji";
        }
    }

    public record Position(
            @JsonProperty("base_sha") String base,
            @JsonProperty("start_sha") String start,
            @JsonProperty("head_sha") String head,
            @JsonProperty("old_path") String oldPath,
            @JsonProperty("new_path") String newPath,
            @JsonProperty("new_line") int line) {
        @JsonProperty("position_type")
        public String type() {
            return "text";
        }
    }

    public record Write(
            Subject subject,
            Optional<String> thread,
            Optional<Location> message,
            String text,
            Optional<Position> position,
            WritePermit permit) {
        public Write {
            Objects.requireNonNull(permit);
            thread.ifPresent(GitLabNotes::requireDiscussion);
        }

        @Override
        public String toString() {
            return "GitLab discussion write";
        }
    }

    public record Resolution(Subject subject, String thread, WritePermit permit) {
        public Resolution {
            requireDiscussion(thread);
            Objects.requireNonNull(permit);
        }
    }

    private static void requireDiscussion(String id) {
        if (!id.matches("[A-Za-z0-9_-]{1,128}")) throw new IllegalArgumentException("Invalid discussion");
    }

    private static String number(String value, String prefix) {
        if (!value.startsWith(prefix) || !value.substring(prefix.length()).matches("[1-9][0-9]*"))
            throw new IllegalArgumentException("Invalid GitLab object");
        return value.substring(prefix.length());
    }

    private static <T> List<T> pages(GitLabCalls.Access access, Class<T[]> type, String path) {
        var result = new ArrayList<T>();
        var seen = new HashSet<String>();
        String page = "1";
        while (seen.size() < 100 && page.matches("[1-9][0-9]*") && seen.add(page)) {
            var response = access.read(TIMEOUT, type, path + "?per_page=100&page={page}", page);
            var rows = Objects.requireNonNull(response.getBody());
            result.addAll(List.of(rows));
            var next = response.getHeaders().getFirst("X-Next-Page");
            if (next == null && rows.length == 100) page = Integer.toString(Integer.parseInt(page) + 1);
            else if (next == null || next.isEmpty()) return List.copyOf(result);
            else page = next;
        }
        throw new IllegalStateException("Incomplete GitLab discussion");
    }

    @SuppressWarnings("unchecked")
    public static <Q, R> R read(GitLabCalls.Access access, Read<Q, R> operation, Q request) {
        if (operation == DISCUSSIONS && request instanceof Subject subject)
            return (R) pages(access, Discussion[].class, subject.path() + "/discussions");
        if (operation == AWARDS && request instanceof OnNote note) return (R) pages(access, Award[].class, note.path());
        throw new SecurityException("Unknown GitLab read");
    }

    @SuppressWarnings("unchecked")
    public static <Q, R> R change(GitLabCalls.Access access, Change<Q, R> operation, Q request, String account) {
        if ((operation == RESOLVE || operation == REOPEN) && request instanceof Resolution resolution) {
            boolean wanted = operation == RESOLVE;
            var answer = resolution
                    .permit()
                    .send(
                            access,
                            TIMEOUT,
                            operation,
                            HttpMethod.PUT,
                            Map.of("resolved", wanted),
                            Discussion.class,
                            resolution.subject().path() + "/discussions/" + resolution.thread())
                    .getBody();
            return (R) Boolean.valueOf(answer != null
                    && answer.id().equals(resolution.thread())
                    && answer.resolved().equals(Optional.of(wanted)));
        }
        if (!(request instanceof Write write)) throw new IllegalArgumentException("Invalid GitLab write");
        var subject = write.subject();
        String discussions = subject.path() + "/discussions";
        if (operation == REMOVE) {
            var location = write.message().orElseThrow();
            String path = location.object().startsWith("award:")
                    ? new OnNote(subject, location.place()).path() + "/" + number(location.object(), "award:")
                    : discussions + "/" + write.thread().orElseThrow() + "/notes/" + number(location.object(), "note:");
            write.permit().send(access, TIMEOUT, operation, HttpMethod.DELETE, null, Void.class, path);
            return (R) Optional.empty();
        }
        if (operation == REACT) {
            var note = new OnNote(subject, write.message().orElseThrow().object());
            var award = write.permit()
                    .send(
                            access,
                            TIMEOUT,
                            operation,
                            HttpMethod.POST,
                            Map.of("name", write.text()),
                            Award.class,
                            note.path())
                    .getBody();
            return (R)
                    (award != null
                                    && award.id() > 0
                                    && award.user() != null
                                    && account.equals(Long.toString(award.user().id()))
                                    && write.text().equals(award.name())
                            ? Optional.of(award.location(note.note()))
                            : Optional.empty());
        }
        Map<String, Object> body = write.position()
                .map(position -> Map.<String, Object>of("body", write.text(), "position", position))
                .orElseGet(() -> Map.of("body", write.text()));
        Note note;
        String thread;
        if (operation == COMMENT) {
            var discussion = write.permit()
                    .send(access, TIMEOUT, operation, HttpMethod.POST, body, Discussion.class, discussions)
                    .getBody();
            if (discussion == null || discussion.notes().size() != 1) return (R) Optional.empty();
            thread = discussion.id();
            note = discussion.notes().getFirst();
        } else if (operation == EDIT || operation == REPLY) {
            thread = write.thread().orElseThrow();
            String path = discussions + "/" + thread + "/notes";
            if (operation == EDIT)
                path += "/" + number(write.message().orElseThrow().object(), "note:");
            note = write.permit()
                    .send(
                            access,
                            TIMEOUT,
                            operation,
                            operation == EDIT ? HttpMethod.PUT : HttpMethod.POST,
                            body,
                            Note.class,
                            path)
                    .getBody();
        } else throw new SecurityException("Unknown GitLab action");
        return (R)
                (note != null
                                && note.id() > 0
                                && note.by(account)
                                && write.text().equals(note.body())
                        ? Optional.of(note.location(thread))
                        : Optional.empty());
    }
}
