package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.capture;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.thread.SlackThreadProjector;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadItemDescriptor;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadProjection;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CitableText;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
public class ThreadCaptureSource {
    public static final SourceKind SOURCE = ThreadItemDescriptor.RECORD_SOURCE;
    public static final String OUTPUT_KEY = "inputs/context/conversation_thread.json";

    private final ObjectMapper mapper;
    private final SlackThreadProjector projection;
    private final SlackThreadRepository threads;
    private final MessageTeams connections;

    public ThreadCaptureSource(
            ObjectMapper mapper,
            SlackThreadProjector projection,
            SlackThreadRepository threads,
            MessageTeams connections) {
        this.mapper = mapper;
        this.projection = projection;
        this.threads = threads;
        this.connections = connections;
    }

    @Transactional(readOnly = true, noRollbackFor = ItemCaptureException.class)
    public CaptureContribution capture(ItemSnapshot pinned, CaptureRequest request) {
        if (!request.sources().contains(SOURCE)) {
            return contribution(Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());
        }
        var integration = pinned.integration();
        if (!ThreadEvents.THREAD.equals(pinned.item().kind())
                || integration == null
                || !IntegrationKind.SLACK.equals(integration.kind())
                || integration.workspaceId() != pinned.item().workspaceId()
                || !IntegrationKind.SLACK.name().equals(pinned.item().sourceTool())
                || !Objects.equals(pinned.item().connectionId(), integration.connectionId()))
            throw new ItemCaptureException(
                    ItemCaptureCode.ITEM_NOT_VISIBLE, "Thread source does not match the pinned item");
        if (!connected(integration)) return noProvider();
        Long sourceId = threads.threadId(pinned.item());
        if (sourceId == null) throw new IllegalArgumentException("Thread source id is required");
        var thread = threads.findByWorkspaceIdAndId(pinned.item().workspaceId(), sourceId);
        if (thread.isEmpty()) {
            return contribution(
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(SOURCE, new SourceCaptureState.Unavailable(SourceAbsenceReason.NOT_FOUND)));
        }
        var candidate = threads.findConsentedCandidateRow(pinned.item().workspaceId(), sourceId);
        if (candidate.isPresent()
                && (!candidate.get().getSlackTeamId().equals(integration.providerAccountId())
                        || !Objects.equals(candidate.get().getConnectionId(), integration.connectionId())))
            return noProvider();
        var row = thread.get();
        if (!Objects.equals(row.getConnectionId(), integration.connectionId())
                || !Objects.equals(row.getSlackTeamId(), integration.providerAccountId())) return noProvider();
        var readability = projection.threadReadability(
                row.getWorkspaceId(),
                Objects.requireNonNull(integration.providerAccountId()),
                row.getSlackChannelId(),
                row.getSlackThreadTs());
        switch (readability) {
            case CONSENT_NOT_ACTIVE -> {
                return contribution(
                        Map.of(),
                        Map.of(),
                        Map.of(),
                        Map.of(),
                        Map.of(),
                        Map.of(SOURCE, new SourceCaptureState.Redacted(SourceAbsenceReason.CONSENT_NOT_ACTIVE)));
            }
            case NOT_FOUND -> {
                return contribution(
                        Map.of(),
                        Map.of(),
                        Map.of(),
                        Map.of(),
                        Map.of(),
                        Map.of(SOURCE, new SourceCaptureState.Unavailable(SourceAbsenceReason.NOT_FOUND)));
            }
            case WORDS_ERASED -> {
                return contribution(
                        Map.of(),
                        Map.of(),
                        Map.of(),
                        Map.of(),
                        Map.of(),
                        Map.of(SOURCE, new SourceCaptureState.Unavailable(SourceAbsenceReason.WORDS_ERASED)));
            }
            case READABLE -> {}
        }
        if (candidate.isEmpty()) {
            return contribution(
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(SOURCE, new SourceCaptureState.Redacted(SourceAbsenceReason.CONSENT_NOT_ACTIVE)));
        }
        var payload = projection.threadPayload(
                row.getWorkspaceId(),
                Objects.requireNonNull(integration.providerAccountId()),
                row.getSlackChannelId(),
                row.getSlackThreadTs());
        String lastTs = row.getLastTs();
        byte[] record = mapper.writeValueAsBytes(payload);
        if (lastTs == null || !ThreadEvents.version(record, lastTs).equals(pinned.version())) {
            throw new ItemCaptureException(ItemCaptureCode.VERSION_UNAVAILABLE, "Thread version changed");
        }
        var settled = projection.threadReadability(
                row.getWorkspaceId(),
                Objects.requireNonNull(integration.providerAccountId()),
                row.getSlackChannelId(),
                row.getSlackThreadTs());
        if (settled != ThreadProjection.ThreadReadability.READABLE)
            return contribution(
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(),
                    Map.of(
                            SOURCE,
                            switch (settled) {
                                case WORDS_ERASED ->
                                    new SourceCaptureState.Unavailable(SourceAbsenceReason.WORDS_ERASED);
                                case NOT_FOUND -> new SourceCaptureState.Unavailable(SourceAbsenceReason.NOT_FOUND);
                                case CONSENT_NOT_ACTIVE, READABLE ->
                                    new SourceCaptureState.Redacted(SourceAbsenceReason.CONSENT_NOT_ACTIVE);
                            }));
        if (!connected(integration)) return noProvider();
        Instant effectiveAt = projection.sourceEffectiveAt(lastTs);
        var files = new LinkedHashMap<String, byte[]>();
        var texts = new ArrayList<CitableText>();
        register(files, texts, OUTPUT_KEY, "context/conversation_thread.json", record);
        registerRecordStrings(payload, "", files, texts);
        var missing = new ArrayList<String>();
        if (payload.path("truncated").asBoolean()) missing.add(ThreadItemDescriptor.THREAD_NOT_STORED_WHOLE);
        if (LeftOutWords.in(payload.path("messages"), "text")) missing.add(LeftOutWords.LIMITATION);
        return new CaptureContribution(
                files,
                Map.of(SOURCE, missing.isEmpty() ? SourceCompleteness.COMPLETE : SourceCompleteness.PARTIAL),
                Map.of(SOURCE, pinned.version().value()),
                Map.of(),
                effectiveAt == null ? Map.of() : Map.of(SOURCE, effectiveAt),
                Map.of(
                        SOURCE,
                        payload.path("messageCount").asInt() == 0
                                ? SourceContentState.EMPTY
                                : SourceContentState.NON_EMPTY),
                Map.of(),
                Map.of(),
                null,
                missing.isEmpty() ? Map.of() : Map.of(SOURCE, missing),
                List.of(),
                List.of(),
                texts);
    }

    /** A refused token can be accepted again, so the capture fails as a wait. Any other end leaves no provider. */
    private boolean connected(WorkspaceConnectionRef pinned) {
        var use = connections.findUse(pinned.workspaceId(), pinned.connectionId());
        if (use.tokenRefused())
            throw new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "Slack refuses the token");
        return use.allowed()
                .filter(team -> !team.teamId().isBlank() && team.ref().equals(pinned))
                .isPresent();
    }

    private static CaptureContribution noProvider() {
        return contribution(
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(SOURCE, new SourceCaptureState.Unavailable(SourceAbsenceReason.NO_PROVIDER)));
    }

    private static CaptureContribution contribution(
            Map<String, byte[]> files,
            Map<SourceKind, SourceCompleteness> completeness,
            Map<SourceKind, String> identities,
            Map<SourceKind, Instant> effectiveAt,
            Map<SourceKind, SourceContentState> contentStates,
            Map<SourceKind, SourceCaptureState> states) {
        return new CaptureContribution(
                files,
                completeness,
                identities,
                Map.of(),
                effectiveAt,
                contentStates,
                states,
                Map.of(),
                null,
                Map.of(),
                List.of(),
                List.of(),
                List.of());
    }

    private static void registerRecordStrings(
            JsonNode node, String pointer, Map<String, byte[]> files, List<CitableText> texts) {
        if (node.isString()) {
            register(
                    files,
                    texts,
                    "inputs/context/conversation_thread_texts/" + texts.size() + ".txt",
                    "context/conversation_thread.json#" + pointer,
                    node.asString().getBytes(StandardCharsets.UTF_8));
        } else if (node.isObject()) {
            node.properties()
                    .forEach(field -> registerRecordStrings(
                            field.getValue(),
                            pointer + "/" + field.getKey().replace("~", "~0").replace("/", "~1"),
                            files,
                            texts));
        } else if (node.isArray()) {
            for (int index = 0; index < node.size(); index++)
                registerRecordStrings(Objects.requireNonNull(node.get(index)), pointer + "/" + index, files, texts);
        }
    }

    private static void register(
            Map<String, byte[]> files, List<CitableText> texts, String stagedPath, String logicalPath, byte[] bytes) {
        files.put(stagedPath, bytes);
        try {
            String digest = HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            texts.add(new CitableText(SOURCE.value(), logicalPath, CitationSide.NEW, null, stagedPath, digest));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is required", e);
        }
    }
}
