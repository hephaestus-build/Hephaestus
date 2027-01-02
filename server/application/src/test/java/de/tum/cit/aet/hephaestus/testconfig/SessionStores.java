package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.doAnswer;

import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import java.net.ConnectException;
import java.time.Instant;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import org.jspecify.annotations.Nullable;
import org.springframework.web.client.ResourceAccessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * A stand-in for the runtime that keeps what each personal session said, forgets what the server tells it to, and exports one
 * entry on each page.
 */
public final class SessionStores {
    public static final String REPEATED = "The review said to limit each retry.";
    public static final String UNRELATED = "You asked for shorter answers.";

    private final ObjectMapper json;
    private final Map<String, List<Entry>> entries = new ConcurrentHashMap<>();
    private volatile boolean paused;
    private volatile @Nullable Runnable betweenPages;

    /** An answer that looked at nothing has no time of a look. A look can name no item, such as one that lists work. */
    private record Entry(String text, @Nullable Instant lookedAt, Set<String> items) {
        private boolean canRepeat(Instant from, Instant to, Set<String> erased) {
            return lookedAt != null
                    && !lookedAt.isBefore(from)
                    && !lookedAt.isAfter(to)
                    && (erased.isEmpty() || items.isEmpty() || !Collections.disjoint(items, erased));
        }
    }

    public SessionStores(RuntimeClient runtime, ObjectMapper json) {
        this.json = json;
        doAnswer(call -> forget(call.getArgument(2), call.getArgument(5)))
                .when(runtime)
                .post(eq("event"), anyLong(), startsWith("session:personal:"), any(), any(), any());
        doAnswer(call -> page(call.getArgument(2), call.getArgument(5)))
                .when(runtime)
                .post(eq("control"), anyLong(), startsWith("session:personal:"), any(), any(), any());
    }

    /** Gives the person a Mentor that looked at a source now, also when a restore brings an earlier one back. */
    public void saidNow(long workspace, long account) {
        said(workspace, account, new Entry(REPEATED, Instant.now(), Set.of()), new Entry(UNRELATED, null, Set.of()));
    }

    /** As {@link #saidNow}, with the time of the look. */
    public void saidAfterALook(long workspace, long account, Instant lookedAt) {
        said(workspace, account, new Entry(REPEATED, lookedAt, Set.of()), new Entry(UNRELATED, null, Set.of()));
    }

    /** Gives the person a Mentor that never looked at a source. */
    public void saidNothingOfASource(long workspace, long account) {
        said(workspace, account, new Entry(UNRELATED, null, Set.of()));
    }

    /** One more answer of a Mentor that the person has. All its looks were now, and each named one of these items. */
    public void alsoSaidOf(long workspace, long account, String text, String... items) {
        stored("session:" + address(workspace, account)).add(new Entry(text, Instant.now(), Set.of(items)));
    }

    private void said(long workspace, long account, Entry... said) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "INSERT INTO session(address, workspace_id, account_id) VALUES (?, ?, ?)"
                                + " ON CONFLICT (address) DO NOTHING",
                        address(workspace, account),
                        workspace,
                        account);
        entries.put(address(workspace, account), new CopyOnWriteArrayList<>(said));
    }

    public List<String> of(long workspace, long account) {
        return stored("session:" + address(workspace, account)).stream()
                .map(Entry::text)
                .toList();
    }

    /** Nobody answers an event of the server while the runtime is paused, but it still exports. */
    public void pause(boolean pause) {
        paused = pause;
    }

    /** Runs once, after the runtime has read the first page of the next export. */
    public void betweenPages(Runnable action) {
        betweenPages = action;
    }

    private JsonNode forget(String owner, JsonNode envelope) {
        if (paused)
            throw new ResourceAccessException("The runtime is away", new ConnectException("Connection refused"));
        var body = envelope.required("body");
        assertThat(body.required("kind").asString()).isEqualTo("uncopy");
        var from = Instant.parse(body.required("from").asString());
        var to = Instant.parse(body.required("to").asString());
        var erased = new HashSet<String>();
        if (body.has("items")) {
            body.required("items").forEach(item -> erased.add(item.asString()));
            assertThat(erased).as("an empty list would end every answer").isNotEmpty();
        }
        stored(owner).removeIf(entry -> entry.canRepeat(from, to, erased));
        return json.readTree("{\"ok\":true,\"value\":{\"position\":1}}");
    }

    private JsonNode page(String owner, JsonNode body) {
        if (body.required("op").asString().equals("erase")) {
            stored(owner).clear();
            return json.readTree("{\"ok\":true,\"value\":{\"state\":\"canceled\"}}");
        }
        assertThat(body.required("op").asString()).isEqualTo("export");
        var all = List.copyOf(stored(owner));
        int next = Integer.parseInt(body.path("cursor").asString("0"));
        var reply = json.createObjectNode().put("ok", true);
        var value = reply.putObject("value").put("state", "finished");
        var rows = value.putArray("rows");
        if (next < all.size()) rows.add(all.get(next).text());
        if (next + 1 < all.size()) value.put("cursor", Integer.toString(next + 1));
        var action = betweenPages;
        betweenPages = null;
        if (action != null) action.run();
        return reply;
    }

    private List<Entry> stored(String owner) {
        return Objects.requireNonNull(entries.get(owner.substring("session:".length())));
    }

    private static String address(long workspace, long account) {
        return "personal:" + workspace + "/" + account;
    }
}
