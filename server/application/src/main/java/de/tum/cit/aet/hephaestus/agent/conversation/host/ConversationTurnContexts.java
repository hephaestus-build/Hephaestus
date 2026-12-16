package de.tum.cit.aet.hephaestus.agent.conversation.host;

import de.tum.cit.aet.hephaestus.agent.context.WorkspaceContextBuilder;
import de.tum.cit.aet.hephaestus.agent.conversation.sandbox.ContextFolderPaths;
import de.tum.cit.aet.hephaestus.agent.conversation.sandbox.TurnAttempt;
import de.tum.cit.aet.hephaestus.agent.conversation.sandbox.TurnContextLoads;
import de.tum.cit.aet.hephaestus.agent.conversation.turn.ConversationTurnAdmission;
import de.tum.cit.aet.hephaestus.agent.conversation.turn.ConversationTurnEvidence;
import de.tum.cit.aet.hephaestus.agent.runtime.FeedbackWritingGuide;
import de.tum.cit.aet.hephaestus.agent.runtime.PiRuntimeFactory;
import de.tum.cit.aet.hephaestus.conversation.BasisSourceEdge;
import de.tum.cit.aet.hephaestus.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.conversation.ConversationContextPathBuilder;
import de.tum.cit.aet.hephaestus.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.conversation.ConversationSituation;
import de.tum.cit.aet.hephaestus.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.conversation.ConversationTurnContextStore;
import de.tum.cit.aet.hephaestus.core.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.practices.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.practices.spi.ConversationClaims;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Builds a turn's context from server-held data and admits its feedback links. */
@Service
@ConditionalOnAgentRuntime
@Profile(ConversationTurnConfiguration.PROFILES)
public class ConversationTurnContexts {

    /** How far back, and over how many results, a problem link looks for the result that carries the problem. */
    static final Duration PROBLEM_LOOKBACK = Duration.ofDays(90);

    static final int PROBLEM_RESULTS = 90;

    private final ConversationContextPathBuilder paths;
    private final TurnSituation situations;
    private final ConversationTurnContextStore turns;
    private final ConversationEntryService entries;
    private final ConversationService conversations;
    private final WorkspaceContextBuilder contextBuilder;
    private final AssessmentPort assessments;
    private final ConversationClaims feedback;
    private final AccountDirectory accounts;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final TurnContextLoads folder;

    public ConversationTurnContexts(
            ConversationContextPathBuilder paths,
            TurnSituation situations,
            ConversationTurnContextStore turns,
            ConversationEntryService entries,
            ConversationService conversations,
            WorkspaceContextBuilder contextBuilder,
            AssessmentPort assessments,
            ConversationClaims feedback,
            AccountDirectory accounts,
            ObjectMapper mapper,
            Clock clock,
            TurnContextLoads folder) {
        this.paths = paths;
        this.situations = situations;
        this.turns = turns;
        this.entries = entries;
        this.conversations = conversations;
        this.contextBuilder = contextBuilder;
        this.assessments = assessments;
        this.feedback = feedback;
        this.accounts = accounts;
        this.mapper = mapper;
        this.clock = clock;
        this.folder = folder;
    }

    /** The model a loop runs a turn with: the one the turn was admitted with. */
    public record Model(
            String apiProtocol,
            String modelId,
            @Nullable Integer contextWindow,
            @Nullable Integer maxOutputTokens,
            @Nullable String reasoningEffort) {}

    /** Hephaestus's system prompt: the conversation's instructions and the feedback writing guide, the same for every turn. */
    static final String SYSTEM_PROMPT =
            new String(PiRuntimeFactory.loadClasspathResource("conversation/system.md"), StandardCharsets.UTF_8)
                    + "\n\n" + FeedbackWritingGuide.text();

    /**
     * Everything the loop needs to run a turn.
     *
     * @param sessionId the Pi session id, which is the conversation id
     * @param entries the Pi session entries before the turn, rendered by the path builder
     * @param prompt the turn's question as the loop passes it to {@code prompt()}
     * @param situation the turn's situation ({@link ConversationSituation})
     * @param contextFolder whether the servers serve read, bash and load_context
     * @param systemPrompt Hephaestus's system prompt, which the loop gives the turn's session
     */
    public record Context(
            UUID sessionId,
            List<ObjectNode> entries,
            String prompt,
            Model model,
            String situation,
            boolean contextFolder,
            String systemPrompt,
            String documents) {}

    /**
     * A built context and the sources outside the conversation that its documents archive holds. The handoff that
     * releases the context binds them ({@link #bindSources}).
     */
    record Prepared(Context context, List<ConversationBasis.Source> sources) {
        /** Whether the archive holds a repository's words, so its handoff marks the sandbox ({@link ConversationTurns#read}). */
        boolean carriesRepository() {
            return sources.stream().anyMatch(source -> source.kind() == BasisSourceEdge.SourceKind.REPOSITORY);
        }
    }

    /**
     * The turn's context: its path, situation, model and documents. Each part reads in a short transaction of its own.
     * Inside one read-write transaction, Hibernate checks every entity the build has loaded before each query, which
     * made a build of minutes, and its locks blocked the run's lease (docs/contributor/agent-runs.mdx § Locks and slow
     * work). So a caller in a transaction is refused.
     */
    Prepared context(TurnAttempt turn) {
        requireNoTransaction();
        var stored = turns.require(turn.workspaceId(), turn.turnId());
        ConversationTurnAdmission admitted = ConversationTurnAdmission.read(stored.getAdmission())
                .orElseThrow(() ->
                        new IllegalStateException("Conversation turn " + turn.turnId() + " has no admitted model"));
        boolean personal = turns.allowsPersonalContext(stored);
        ZoneId zone = personal ? zone(turn) : AccountDirectory.DEFAULT_TIME_ZONE;
        ConversationContextPathBuilder.TurnContext path = paths.forTurn(turn.workspaceId(), turn.turnId(), zone);
        var sources = new ArrayList<ConversationBasis.Source>();
        Map<String, byte[]> built = build(turn, path.questionEntryId(), zone, personal, sources);
        String situation;
        if (personal) {
            String loadable = folder.situation(turn);
            situation = situations.render(turn, zone, admitted.route())
                    + "\n"
                    + (loadable.isEmpty() ? "" : loadable + "\n")
                    + ConversationTurnEvidence.receipt(mapper, built);
        } else {
            situation = situations.withoutPersonalContext(turn, zone);
        }
        var effort = admitted.reasoningEffort();
        var context = new Context(
                path.sessionId(),
                path.entries(),
                path.prompt(),
                new Model(
                        admitted.route().apiProtocol(),
                        admitted.model(),
                        admitted.contextWindow(),
                        admitted.maxOutputTokens(),
                        effort == null ? null : effort.name()),
                situation,
                personal,
                SYSTEM_PROMPT,
                Base64.getEncoder()
                        .encodeToString(folder.documentsArchive(
                                turn, prettyDocuments(built), ContextTimes.local(clock.instant(), zone), personal)));
        return new Prepared(context, List.copyOf(sources));
    }

    /**
     * Binds the sources of a context to the turn's attempt, in the handoff that releases the context: the caller holds
     * the sandbox and the turn ({@link ConversationTurns#read}).
     */
    void bindSources(TurnAttempt turn, Prepared prepared) {
        // The build runs outside the handoff transaction. A revocation during the build requires a new archive.
        if (prepared.context().contextFolder() && !allowsPersonalContext(turn)) throw ConversationTurns.busy();
        // A source erased after the build read it: the loop asks again and gets a context built on current data.
        if (!turns.bindSources(turn.workspaceId(), turn.turnId(), prepared.sources())) throw ConversationTurns.busy();
    }

    private Map<String, byte[]> prettyDocuments(Map<String, byte[]> documents) {
        Map<String, byte[]> pretty = new LinkedHashMap<>();
        documents.forEach((path, bytes) -> pretty.put(path, pretty(bytes)));
        return pretty;
    }

    private static void requireNoTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("A turn's context is built outside any transaction");
    }

    /**
     * A fetched document and the repositories whose words it holds. The handoff that answers the fetch binds them
     * ({@link #bindFetch}).
     */
    record Fetched(String document, Set<Long> repositories) {}

    boolean allowsPersonalContext(TurnAttempt turn) {
        return turns.allowsPersonalContext(turns.require(turn.workspaceId(), turn.turnId()));
    }

    /**
     * Reads an item document from its owning source, with that source's workspace and developer checks. Like
     * {@link #context}, it refuses a caller in a transaction.
     */
    Optional<Fetched> document(TurnAttempt turn, String path) {
        requireNoTransaction();
        if (!allowsPersonalContext(turn)) return Optional.empty();
        Set<Long> repositories = new TreeSet<>();
        boolean everySurface = everySurface(turn);
        var sources = new ConversationContextRequest.Sources() {
            @Override
            public void outlineDocument(long documentId, String file) {
                // No Outline document is fetched by its path: Outline sends its documents in the archive.
                throw new IllegalStateException("An Outline document is not fetched");
            }

            @Override
            public void repository(long repositoryId, String file) {
                repositories.add(repositoryId);
            }

            @Override
            public boolean everySurface() {
                return everySurface;
            }
        };
        return ContextFolderPaths.requestedDocument(path)
                .flatMap(relative -> contextBuilder.read(turn.workspaceId(), turn.accountId(), relative, sources))
                .map(item -> new Fetched(
                        mapper.writerWithDefaultPrettyPrinter()
                                .writeValueAsString(ContextTimes.local(item, zone(turn))),
                        Set.copyOf(repositories)));
    }

    /** Binds the repositories of a fetched document, in the handoff that answers the fetch ({@link ConversationTurns#read}). */
    void bindFetch(TurnAttempt turn, Fetched fetched) {
        if (!allowsPersonalContext(turn)) throw ConversationTurns.busy();
        turns.bindFetch(
                turn.workspaceId(), turn.turnId(), BasisSourceEdge.SourceKind.REPOSITORY, fetched.repositories());
    }

    /**
     * Binds a loaded repository and its commit, in the last handoff before its archive streams ({@link
     * ConversationTurns#write}).
     */
    void bindLoad(TurnAttempt turn, long repositoryId, String commit) {
        turns.bindLoad(turn.workspaceId(), turn.turnId(), BasisSourceEdge.SourceKind.REPOSITORY, repositoryId, commit);
    }

    private byte[] pretty(byte[] document) {
        try {
            return mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(mapper.readTree(document));
        } catch (JacksonException notJson) {
            return document;
        }
    }

    /** Whether the turn may link this result: one of the developer's own, readable in a conversation. */
    public boolean admitsResult(TurnAttempt turn, UUID resultId) {
        if (!allowsPersonalContext(turn)) return false;
        return assessments
                .observation(turn.workspaceId(), turn.accountId(), resultId)
                .isPresent();
    }

    /** Whether the turn may link this problem. A problem is shown under its result, which decides for both. */
    public boolean admitsProblem(TurnAttempt turn, UUID problemId) {
        if (!allowsPersonalContext(turn)) return false;
        return assessments
                .observations(
                        turn.workspaceId(), turn.accountId(), clock.instant().minus(PROBLEM_LOOKBACK), PROBLEM_RESULTS)
                .entries()
                .stream()
                .filter(entry -> entry.problems().stream()
                        .anyMatch(problem -> problem.problemId().equals(problemId)))
                .map(AssessmentPort.Observation::resultId)
                .findFirst()
                .filter(resultId -> admitsResult(turn, resultId))
                .isPresent();
    }

    /**
     * Claims the conversation copy of the feedback for the turn's attempt, so its words may be shown now. A repeat in
     * the same attempt keeps the claim it holds.
     *
     * @return whether the attempt holds the claim
     */
    public boolean showFeedback(TurnAttempt turn, UUID feedbackId) {
        var stored = turns.require(turn.workspaceId(), turn.turnId());
        if (stored.getSurface() == ConversationTurn.Surface.SYSTEM || !turns.allowsPersonalContext(stored))
            return false;
        return feedback.claimConversationCopy(
                        turn.workspaceId(), turn.accountId(), feedbackId, turn.turnId(), turn.attempt())
                .isPresent();
    }

    /**
     * One hit of {@code search_conversation}, with the conversation it belongs to named as Hephaestus sees it.
     *
     * @param createdAt in the developer's zone, as every time a turn reads ({@link ContextTimes})
     */
    public record SearchHit(
            UUID entryId, String branch, String createdAt, String surface, String kind, String excerpt) {}

    /** The hits of {@code search_conversation}, each bound to the attempt's basis before it answers. */
    public List<SearchHit> search(TurnAttempt turn, ConversationEntryService.SearchQuery query) {
        UUID main =
                conversations.require(turn.workspaceId(), turn.conversationId()).rootId();
        ZoneId zone = allowsPersonalContext(turn) ? zone(turn) : AccountDirectory.DEFAULT_TIME_ZONE;
        return entries.searchForTurn(turn.workspaceId(), turn.turnId(), query).stream()
                .map(hit -> new SearchHit(
                        hit.entryId(),
                        hit.conversationId().equals(turn.conversationId())
                                ? "this"
                                : hit.conversationId().equals(main) ? "main" : "thread",
                        ContextTimes.local(hit.createdAt(), zone),
                        hit.surface().name(),
                        hit.kind().name(),
                        hit.excerpt()))
                .toList();
    }

    private boolean everySurface(TurnAttempt turn) {
        return turns.readsEverySurface(turn.workspaceId(), turn.turnId());
    }

    private ZoneId zone(TurnAttempt turn) {
        return accounts.timeZone(turn.accountId()).orElse(AccountDirectory.DEFAULT_TIME_ZONE);
    }

    /** The turn's context documents, each time in them in the developer's zone ({@link ContextTimes}). */
    private Map<String, byte[]> build(
            TurnAttempt turn,
            UUID questionEntryId,
            ZoneId zone,
            boolean personal,
            List<ConversationBasis.Source> sources) {
        boolean everySurface = everySurface(turn);
        Map<String, byte[]> built = contextBuilder.build(new ConversationContextRequest(
                turn.workspaceId(),
                turn.accountId(),
                turn.conversationId(),
                questionEntryId,
                personal,
                new ConversationContextRequest.Sources() {
                    @Override
                    public void outlineDocument(long documentId, String file) {
                        sources.add(new ConversationBasis.Source(
                                BasisSourceEdge.SourceKind.OUTLINE_DOCUMENT, documentId, file));
                    }

                    @Override
                    public void repository(long repositoryId, String file) {
                        sources.add(new ConversationBasis.Source(
                                BasisSourceEdge.SourceKind.REPOSITORY, repositoryId, file));
                    }

                    @Override
                    public boolean everySurface() {
                        return everySurface;
                    }
                }));
        Map<String, byte[]> local = new LinkedHashMap<>();
        built.forEach((key, bytes) -> local.put(key, local(bytes, zone)));
        return local;
    }

    private byte[] local(byte[] document, ZoneId zone) {
        try {
            return mapper.writeValueAsBytes(ContextTimes.local(mapper.readTree(document), zone));
        } catch (JacksonException notJson) {
            return document;
        }
    }
}
