package de.tum.cit.aet.hephaestus.testconfig;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.TreeSet;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * The model names that a live endpoint gives in its answers. The requested name can be an alias, so only the answers
 * say which model it was.
 */
public final class ServedModels {
    private static final JsonMapper MAPPER = new JsonMapper();

    // Both guarded by this: answers can arrive on several threads.
    private final TreeSet<String> names = new TreeSet<>();
    private boolean unnamed;

    /** The names, sorted. Empty when an answer named no model, because then the model of the result is not known. */
    public synchronized List<String> names() {
        return unnamed ? List.of() : List.copyOf(names);
    }

    public synchronized void clear() {
        names.clear();
        unnamed = false;
    }

    /** Reads one successful answer, whose body follows in {@link Answer#accept}. */
    public Answer answer(boolean eventStream) {
        return new Answer(eventStream);
    }

    private synchronized void add(String name) {
        names.add(name);
    }

    private synchronized void addUnnamed() {
        unnamed = true;
    }

    /** One answer. A streamed one is read line by line, so its model is known before its last event is passed on. */
    public final class Answer {
        private final boolean eventStream;
        private final ByteArrayOutputStream pending = new ByteArrayOutputStream();
        private boolean named;
        private boolean ended;

        private Answer(boolean eventStream) {
            this.eventStream = eventStream;
        }

        public void accept(byte[] bytes, int length) {
            for (int index = 0; index < length; index++) {
                if (eventStream && bytes[index] == '\n') readLine();
                else pending.write(bytes[index]);
            }
        }

        /** The body is complete. An answer that was cut before this call is no answer, and misses no name. */
        public void end() {
            if (ended) return;
            if (eventStream) readLine();
            else read(pending.toString(StandardCharsets.UTF_8));
            finish();
        }

        private void readLine() {
            String line = pending.toString(StandardCharsets.UTF_8).strip();
            pending.reset();
            if (!line.startsWith("data:")) return;
            String data = line.substring(5).strip();
            if (data.equals("[DONE]")) finish();
            else read(data);
        }

        private void read(String json) {
            try {
                String name = MAPPER.readTree(json).path("model").asString("");
                if (name.isBlank()) return;
                named = true;
                add(name);
            } catch (JacksonException unreadable) {
                // A body or an event that is not JSON names no model.
            }
        }

        private void finish() {
            if (!ended && !named) addUnnamed();
            ended = true;
        }
    }
}
