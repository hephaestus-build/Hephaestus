package de.tum.cit.aet.hephaestus.reviews.review.live;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** A stream without a request: it keeps what the hub sends. */
class RecordedStream extends SseEmitter {
    private final List<String> changed = new CopyOnWriteArrayList<>();
    private final List<String> comments = new CopyOnWriteArrayList<>();
    private volatile boolean completed;
    private volatile boolean failing;

    @Override
    public void send(SseEventBuilder event) throws IOException {
        if (failing) throw new IOException("simulated socket close");
        String wire =
                event.build().stream().map(part -> part.getData().toString()).collect(Collectors.joining());
        for (String line : wire.lines().toList()) {
            if (line.startsWith("id:")) changed.add(line.substring("id:".length()));
            else if (line.startsWith(":")) comments.add(line.substring(1));
        }
    }

    @Override
    public void complete() {
        completed = true;
    }

    void failSends() {
        failing = true;
    }

    /** The cursor of each {@code changed} event. */
    List<String> changed() {
        return changed;
    }

    List<String> comments() {
        return comments;
    }

    boolean completed() {
        return completed;
    }
}
