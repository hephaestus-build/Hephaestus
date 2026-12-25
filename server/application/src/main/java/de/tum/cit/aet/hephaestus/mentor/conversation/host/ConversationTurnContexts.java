package de.tum.cit.aet.hephaestus.mentor.conversation.host;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.agentruns.conversation.turn.ConversationTurnAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.model.RunModelStarts;
import de.tum.cit.aet.hephaestus.agentruns.runtime.FeedbackWritingGuide;
import de.tum.cit.aet.hephaestus.agentruns.runtime.PiRuntimeFactory;
import de.tum.cit.aet.hephaestus.mentor.context.WorkspaceContextBuilder;
import de.tum.cit.aet.hephaestus.mentor.conversation.BasisSourceEdge;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationContextPathBuilder;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSearch;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSituation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnContextStore;
import de.tum.cit.aet.hephaestus.mentor.conversation.sandbox.ContextFolderPaths;
import de.tum.cit.aet.hephaestus.mentor.conversation.sandbox.TurnAttempt;
import de.tum.cit.aet.hephaestus.mentor.conversation.sandbox.TurnContextLoads;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnEvidence;
import de.tum.cit.aet.hephaestus.mentor.memory.GoalForAnswer;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationClaims;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.reviews.spi.AssessmentPort;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest.Access;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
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

    private final ConversationContextPathBuilder paths;
    private final TurnSituation situations;
    private final ConversationTurnContextStore turns;
    private final ConversationSearch searches;
    private final ConversationService conversations;
    private final WorkspaceContextBuilder contextBuilder;
    private final AssessmentPort assessments;
    private final ConversationClaims feedback;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final TurnContextLoads folder;
    private final RunModelStarts models;

    public ConversationTurnContexts(
            ConversationContextPathBuilder paths,
            TurnSituation situations,
            ConversationTurnContextStore turns,
            ConversationSearch searches,
            ConversationService conversations,
            WorkspaceContextBuilder contextBuilder,
            AssessmentPort assessments,
            ConversationClaims feedback,
            ObjectMapper mapper,
            Clock clock,
            TurnContextLoads folder,
            RunModelStarts models) {
        this.paths = paths;
        this.situations = situations;
        this.turns = turns;
        this.searches = searches;
        this.conversations = conversations;
        this.contextBuilder = contextBuilder;
        this.assessments = assessments;
        this.feedback = feedback;
        this.mapper = mapper;
        this.clock = clock;
        this.folder = folder;
        this.models = models;
    }

    /**
     * What a turn does with a question about a talk that only the summary holds. It stands beside the question and only
     * where it applies: in the prompt, the model often answered from general knowledge and did not search.
     */
    private static final String OLDER_TALKS = """
            You see only a summary of their older messages, not the words. When this message speaks of a talk that \
            is not in the messages above, first call `search_conversation` with two or three words of it, also when \
            you could answer without it or it names a person. Search at most three times. Then begin with the reason \
            or the fact that they gave in that talk, in their last hit `from` "developer" there: "In May you said \
            that …". Answer the new question from that. Your own old advice is a hit `from` "you", not what they \
            said: do not begin with it, also when they ask for it. A deleted message does not come back: when their \
            answer is missing there, say that you cannot find it, never that they did not give it.
            """;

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
     * @param loadContext whether this developer has a repository that the turn can load
     * @param linkFeedback whether the turn can show observations and feedback, which needs full access
     * @param systemPrompt Hephaestus's system prompt, which the loop gives the turn's session
     */
    public record Context(
            UUID sessionId,
            List<ObjectNode> entries,
            String prompt,
            Model model,
            String situation,
            boolean loadContext,
            boolean linkFeedback,
            String systemPrompt,
            String documents) {}

    /**
     * A built context, the sources outside the conversation that its archive and situation hold, and the goal whose words
     * the situation gives. The handoff that releases the context binds the sources ({@link #bindSources}).
     */
    record Prepared(
            Context context, List<ConversationBasis.Source> sources, Access access, Optional<GoalForAnswer> goal) {}

    /**
     * The turn's context: its path, situation, model and documents. Each part reads in a short transaction of its own.
     * Inside one read-write transaction, Hibernate checks every entity the build has loaded before each query, which
     * made a build of minutes, and its locks blocked the run's lease (docs/contributor/agent-runs.mdx § Locks and slow
     * work). So a caller in a transaction is refused.
     */
    Prepared context(TurnAttempt turn) {
        requireNoTransaction();
        ConversationTurnAdmission admitted = ConversationTurnAdmission.read(
                        turns.admission(turn.workspaceId(), turn.turnId()), models::isPrice)
                .orElseThrow(() ->
                        new IllegalStateException("Conversation turn " + turn.turnId() + " has no admitted model"));
        Access access = access(turn);
        boolean full = access == Access.FULL;
        ZoneId zone = full ? situations.zone(turn) : AccountDirectory.DEFAULT_TIME_ZONE;
        ConversationContextPathBuilder.TurnContext path = paths.forTurn(turn.workspaceId(), turn.turnId(), zone);
        var sources = new ArrayList<ConversationBasis.Source>();
        Map<String, byte[]> built = build(turn, path.questionEntryId(), zone, access, sources);
        Optional<GoalForAnswer> goal = full ? situations.goal(turn) : Optional.empty();
        String situation;
        // The turn gets the tool only where the situation names a repository to load.
        String loadable = full ? folder.situation(turn) : "";
        boolean canLoad = !loadable.isEmpty();
        if (full) {
            situation = withOlderTalks(path, situations.render(turn, zone, admitted.route(), goal, sources))
                    + "\n"
                    + (loadable.isEmpty() ? "" : loadable + "\n")
                    + ConversationTurnEvidence.receipt(mapper, built);
        } else {
            situation = withOlderTalks(path, situations.restricted(turn, zone)) + "\n" + ConversationTurnEvidence.START;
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
                canLoad,
                full,
                SYSTEM_PROMPT,
                Base64.getEncoder()
                        .encodeToString(folder.documentsArchive(
                                turn,
                                prettyDocuments(built),
                                ContextTimes.local(clock.instant(), zone),
                                full,
                                canLoad)));
        return new Prepared(context, List.copyOf(sources), access, goal);
    }

    private static String withOlderTalks(ConversationContextPathBuilder.TurnContext path, String situation) {
        if (!path.holdsASummary()) return situation;
        int close = situation.lastIndexOf(TurnSituation.CLOSE);
        return situation.substring(0, close) + OLDER_TALKS + situation.substring(close);
    }

    /**
     * Binds the sources of a context to the turn's attempt, in the handoff that releases the context: the caller holds
     * the sandbox and the turn ({@link ConversationTurns#read}).
     */
    void bindSources(TurnAttempt turn, Prepared prepared) {
        // The build runs outside the handoff transaction. A revocation during the build requires a new archive.
        if (prepared.access() == Access.GRANTED && access(turn) != Access.GRANTED) throw ConversationTurns.busy();
        // A source erased after the build read it: the loop asks again and gets a context built on current data.
        if (!turns.bindSources(turn.workspaceId(), turn.turnId(), prepared.sources())) throw ConversationTurns.busy();
        // The person changed or forgot the goal during the build, or saved it for another workspace.
        if (prepared.access() == Access.FULL && !situations.goal(turn).equals(prepared.goal()))
            throw ConversationTurns.busy();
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

    /** A fetched document and the sources whose words it holds. The handoff that answers it binds them ({@link #bindFetch}). */
    record Fetched(String document, List<ConversationBasis.Source> sources) {
        boolean holdsRepositoryWords() {
            return sources.stream().anyMatch(source -> source.kind() == BasisSourceEdge.SourceKind.REPOSITORY);
        }
    }

    /**
     * Keeps what the context sources name, for the handoff that releases their documents.
     *
     * @param items the issues and pull requests by the file that holds them, which {@link #namePeople} turns into people
     */
    private record NamedSources(
            List<ConversationBasis.Source> named, Map<String, Set<Long>> items, boolean everySurface)
            implements ConversationContextRequest.Sources {
        @Override
        public void outlineDocument(long documentId, String file) {
            name(BasisSourceEdge.SourceKind.OUTLINE_DOCUMENT, documentId, file);
        }

        @Override
        public void repository(long repositoryId, String file) {
            name(BasisSourceEdge.SourceKind.REPOSITORY, repositoryId, file);
        }

        @Override
        public void scmItem(long itemId, String file) {
            items.computeIfAbsent(file, named -> new HashSet<>()).add(itemId);
        }

        @Override
        public void chatThread(long threadId, String file) {
            name(BasisSourceEdge.SourceKind.CHAT_THREAD, threadId, file);
        }

        @Override
        public void result(UUID resultId, String file) {
            named.add(ConversationBasis.Source.of(BasisSourceEdge.SourceKind.RESULT, resultId, file));
        }

        @Override
        public void feedback(UUID feedbackId, String file) {
            named.add(ConversationBasis.Source.of(BasisSourceEdge.SourceKind.FEEDBACK, feedbackId, file));
        }

        private void name(BasisSourceEdge.SourceKind kind, long id, String file) {
            named.add(new ConversationBasis.Source(kind, id, file));
        }
    }

    /**
     * Names everyone who has a role on an item now, because an erasure cannot see a comment that is deleted by then. It
     * names the item too while the author of a commit there has no profile.
     */
    private void namePeople(NamedSources sources) {
        Set<Long> all = sources.items().values().stream().flatMap(Set::stream).collect(Collectors.toSet());
        // Asked first: an author who is linked between the two reads is then named twice, and not at all otherwise.
        var unlinked = turns.withUnlinkedAuthors(all);
        var people = turns.peopleOn(all);
        sources.items()
                .forEach((file, items) -> items.stream()
                        .filter(unlinked::contains)
                        .forEach(item -> sources.name(BasisSourceEdge.SourceKind.SCM_ITEM, item, file)));
        sources.items()
                .forEach((file, items) -> items.stream()
                        .flatMap(item -> people.getOrDefault(item, Set.of()).stream())
                        .distinct()
                        .forEach(person -> sources.name(BasisSourceEdge.SourceKind.PERSON, person, file)));
    }

    private Access access(TurnAttempt turn) {
        if (hasFullAccess(turn)) return Access.FULL;
        return turns.hasPersonalContextGrant(turn.workspaceId(), turn.turnId()) ? Access.GRANTED : Access.WORKSPACE;
    }

    boolean hasFullAccess(TurnAttempt turn) {
        return turns.readsEverySurface(turn.workspaceId(), turn.turnId());
    }

    /**
     * Reads an item document from its owning source, with that source's workspace and developer checks. Like
     * {@link #context}, it refuses a caller in a transaction.
     */
    Optional<Fetched> document(TurnAttempt turn, String path) {
        requireNoTransaction();
        Access access = access(turn);
        boolean everySurface = access == Access.FULL;
        var sources = new NamedSources(new ArrayList<>(), new HashMap<>(), everySurface);
        var found = ContextFolderPaths.requestedDocument(path)
                .flatMap(relative ->
                        contextBuilder.read(turn.workspaceId(), turn.accountId(), relative, access, sources));
        namePeople(sources);
        return found.map(item -> new Fetched(
                mapper.writerWithDefaultPrettyPrinter()
                        .writeValueAsString(ContextTimes.local(
                                item, everySurface ? situations.zone(turn) : AccountDirectory.DEFAULT_TIME_ZONE)),
                List.copyOf(sources.named())));
    }

    /** Binds the sources of a fetched document, in the handoff that answers the fetch ({@link ConversationTurns#read}). */
    void bindFetch(TurnAttempt turn, Fetched fetched) {
        if (access(turn) == Access.WORKSPACE) throw ConversationTurns.busy();
        turns.bindFetch(turn.workspaceId(), turn.turnId(), fetched.sources());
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
        if (!hasFullAccess(turn)) return false;
        return assessments
                .observation(turn.workspaceId(), turn.accountId(), resultId)
                .isPresent();
    }

    /** Whether the turn may link this problem. A problem is shown under its result, which decides for both. */
    public boolean admitsProblem(TurnAttempt turn, UUID problemId) {
        if (!hasFullAccess(turn)) return false;
        return assessments
                .observationOfProblem(turn.workspaceId(), turn.accountId(), problemId)
                .isPresent();
    }

    /**
     * Claims the conversation copy of the feedback for the turn's attempt, so its words may be shown now. A repeat in
     * the same attempt keeps the claim it holds.
     *
     * @return whether the attempt holds the claim
     */
    public boolean showFeedback(TurnAttempt turn, UUID feedbackId) {
        if (!hasFullAccess(turn)) return false;
        return feedback.claimConversationCopy(
                        turn.workspaceId(), turn.accountId(), feedbackId, turn.turnId(), turn.attempt())
                .isPresent();
    }

    /**
     * One hit of {@code search_conversation}, with the conversation it belongs to named as Hephaestus sees it.
     *
     * @param createdAt in the developer's zone, as every time a turn reads ({@link ContextTimes})
     * @param from {@code developer} or {@code you}, which is Hephaestus: with the ledger's own kinds, the model gave
     *     its old words as the developer's
     */
    public record SearchHit(
            UUID entryId, String branch, String createdAt, String surface, String from, String excerpt) {}

    /** The hits of {@code search_conversation}, each bound to the attempt's basis before it answers. */
    public List<SearchHit> search(TurnAttempt turn, ConversationSearch.SearchQuery query) {
        UUID main =
                conversations.require(turn.workspaceId(), turn.conversationId()).rootId();
        ZoneId zone = hasFullAccess(turn) ? situations.zone(turn) : AccountDirectory.DEFAULT_TIME_ZONE;
        return searches.searchForTurn(turn.workspaceId(), turn.turnId(), query).stream()
                .map(hit -> new SearchHit(
                        hit.entryId(),
                        hit.conversationId().equals(turn.conversationId())
                                ? "this"
                                : hit.conversationId().equals(main) ? "main" : "thread",
                        ContextTimes.local(hit.createdAt(), zone),
                        hit.surface().name(),
                        hit.kind() == ConversationEntry.Kind.USER ? "developer" : "you",
                        hit.excerpt()))
                .toList();
    }

    /** The turn's context documents, each time in them in the developer's zone ({@link ContextTimes}). */
    private Map<String, byte[]> build(
            TurnAttempt turn,
            UUID questionEntryId,
            ZoneId zone,
            Access access,
            List<ConversationBasis.Source> sources) {
        var named = new NamedSources(sources, new HashMap<>(), access == Access.FULL);
        Map<String, byte[]> built = contextBuilder.build(new ConversationContextRequest(
                turn.workspaceId(), turn.accountId(), turn.conversationId(), questionEntryId, access, named));
        namePeople(named);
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
