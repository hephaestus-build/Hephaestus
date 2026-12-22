package de.tum.cit.aet.hephaestus.workspaces.isolation;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/**
 * What the route sweep sends: one {@link Case} for each request that the names of a route's inputs do not give, and
 * the inputs that are no ids. A route is written as its method and its path below {@code /workspaces/{workspaceSlug}},
 * or below the API prefix when the path starts with {@code //}.
 *
 * <p>A value names the kind of record it asks for, such as {@code ${review}}; {@link WorkspaceRouteFixture#facts}
 * holds the id. A JSON body is written with single quotes.
 */
final class RouteCases {
    /**
     * One request of a route. {@code values} fill the path variables and the query parameters by name, {@code body} is
     * the JSON body.
     *
     * @param status the status of the owner's own request when it is no success, with {@code reason}
     * @param alike the inputs whose own value gets the answer for an unknown one, with the reason
     */
    record Case(
            String route,
            Map<String, String> values,
            @Nullable String body,
            Map<String, String> headers,
            @Nullable Integer status,
            @Nullable String reason,
            boolean instanceAdmin,
            Map<String, String> alike,
            @Nullable String given) {

        Case with(String name, String value) {
            var more = new LinkedHashMap<>(values);
            more.put(name, value);
            return new Case(route, more, body, headers, status, reason, instanceAdmin, alike, given);
        }

        Case body(String json) {
            return new Case(route, values, json, headers, status, reason, instanceAdmin, alike, given);
        }

        /** The version of the record that the request changes. It is read just before the request. */
        Case ifMatch(String value) {
            return new Case(
                    route, values, body, Map.of("If-Match", value), status, reason, instanceAdmin, alike, given);
        }

        /** The owner's own request is refused for a cause of its own, which still differs from the unknown answer. */
        Case answers(int refusal, String why) {
            return new Case(route, values, body, headers, refusal, why, instanceAdmin, alike, given);
        }

        Case asInstanceAdmin() {
            return new Case(route, values, body, headers, status, reason, true, alike, given);
        }

        /** The answer is the same for a record of the workspace and an unknown one in this input, for this reason. */
        Case alike(String input, String why) {
            var more = new LinkedHashMap<>(alike);
            more.put(input, why);
            return new Case(route, values, body, headers, status, reason, instanceAdmin, more, given);
        }

        /** A change of the seed that the request needs, in SQL. It is undone with what the request wrote. */
        Case given(String sql) {
            return new Case(route, values, body, headers, status, reason, instanceAdmin, alike, sql);
        }
    }

    private RouteCases() {}

    static Case on(String route) {
        return new Case(route, Map.of(), null, Map.of(), null, null, false, Map.of(), null);
    }

    private static final List<Case> CASES = List.of(
            // Workspace and people
            on("DELETE ").answers(409, "A sync of the workspace runs."),
            on("PATCH /features").body("{'practicesEnabled':true}"),
            on("PATCH /public-activity").body("{'publicActivityEnabled':false}"),
            on("PATCH /passkey-policy")
                    .body("{'required':false}")
                    .answers(403, "The change asks for a passkey, which no request here holds."),
            on("PATCH /status").body("{'status':'SUSPENDED'}"),
            on("PUT /status/erasure").answers(409, "Only a closed workspace is erased this way."),
            on("DELETE /status/erasure"),
            on("DELETE /members/me").answers(409, "The only owner cannot leave."),
            on("PUT /support-resources").body("{'text':'Ask the desk'}"),
            on("POST /product-feedback")
                    .body("{'kind':'IDEA','message':'A shorter list','pagePath':'/','share':false}"),
            on("POST /members/owner")
                    .body("{'accountId':'${admin}'}")
                    .asInstanceAdmin()
                    .answers(409, "The workspace has an owner.")
                    .alike("accountId", "The workspace has an owner, which the server checks before the account."),
            on("PATCH /members/{accountId}/hidden").body("{'hidden':true}"),
            on("GET /members").with("team", "${scmTeam}"),
            on("GET /config-audit").with("entityType", "TEAM_PROJECT").with("entityId", "${team}"),
            on("GET /config-audit").with("actorId", "${member}"),
            on("GET /config-audit/count").with("entityType", "TEAM_PROJECT").with("entityId", "${team}"),
            on("GET /config-audit/count").with("actorId", "${member}"),
            on("PATCH /activity/people/{userId}/automation").with("treatAsAutomation", "true"),
            on("PATCH /activity/people/{userId}/public-visibility").with("hidden", "true"),
            on("PATCH /teams/{id}/visibility").with("id", "${scmTeam}").body("{'hidden':true}"),
            on("PUT /teams/{teamId}/labels/{labelId}").with("teamId", "${scmTeam}"),
            on("DELETE /teams/{teamId}/labels/{labelId}").with("teamId", "${scmTeam}"),
            on("PATCH /teams/{teamId}/repositories/{repositoryId}/visibility")
                    .with("teamId", "${scmTeam}")
                    .body("{'hidden':true}"),
            on("PUT /onboarding/me/ai-choice").body("{'choice':'IN_HOUSE_ONLY'}"),
            on("PUT /onboarding/settings")
                    .body(
                            "{'enabled':true,'requiredConnectionIds':['${outlineConnection}'],'revision':${onboardingRevision}}"),
            // Repositories and connections
            on("POST /repositories")
                    .with("nameWithOwner", "${repo}")
                    .answers(400, "The GitHub App of the workspace chooses its repositories.")
                    .alike("nameWithOwner", "The GitHub App of the workspace chooses its repositories."),
            on("DELETE /repositories")
                    .with("nameWithOwner", "${repo}")
                    .answers(400, "The GitHub App of the workspace chooses its repositories.")
                    .alike("nameWithOwner", "The GitHub App of the workspace chooses its repositories."),
            on("GET /repositories/selection").answers(409, "Only a workspace on GitLab has a selection."),
            on("PATCH /repositories/selection")
                    .body("{'repositorySelection':'ALL'}")
                    .answers(409, "Only a workspace on GitLab has a selection."),
            on("PATCH /token")
                    .body("{'personalAccessToken':'token'}")
                    .answers(409, "The GitHub App of the workspace has no such token."),
            on("POST /connections")
                    .body("{'kind':'GITLAB','userInput':{}}")
                    .answers(400, "A connection starts with a secret of the provider."),
            on("PUT /connections/outline/token").body("{'token':'ol_api_token'}"),
            on("GET /connections/{id}").with("id", "${connection}"),
            on("PATCH /connections/{id}/status")
                    .with("id", "${slackConnection}")
                    .body("{'state':'SUSPENDED','reason':'A pause'}"),
            // The connection syncs already, so the answer is that sync and none starts.
            on("POST /connections/{connectionId}/sync/jobs")
                    .with("connectionId", "${outlineConnection}")
                    .body("{'type':'RECONCILIATION'}"),
            on("PATCH /connections/{connectionId}/sync/jobs/{jobId}")
                    .with("connectionId", "${outlineConnection}")
                    .with("jobId", "${outlineJob}")
                    .body("{'cancelRequested':true}"),
            on("POST /connections/{connectionId}/provider-repairs/{repairId}/release")
                    .body("{'confirmedGone':true,'identityHash':'${repairHash}'}")
                    .asInstanceAdmin(),
            on("POST /integrations/dead-letters/{id}/replays").with("id", "${deadLetter}"),
            on("POST /outline/collections").body("{'collectionId':'${collection}'}"),
            on("PATCH /outline/collections/{collectionId}").body("{'state':'PAUSED'}"),
            on("POST /slack/channels").body("{'slackChannelId':'${channel}','channelName':'general'}"),
            on("PATCH /slack/channels/{slackChannelId}").body("{'consentState':'PAUSED','reason':'A pause'}"),
            on("PUT /slack/me/personal-context")
                    .body("{'termsVersion':1}")
                    .answers(404, "The caller has no Slack account of the workspace."),
            on("PATCH /slack/me/preferences")
                    .body("{'channelMessagesAllowed':true}")
                    .answers(404, "The caller has no Slack account of the workspace."),
            // Models
            on("PUT /llm/budget").body("{'monthlyBudgetUsd':50}"),
            on("PUT //admin/workspaces/{workspaceSlug}/llm/budget")
                    .body("{'monthlyBudgetUsd':50}")
                    .asInstanceAdmin(),
            on("POST /llm/connections").body("""
                    {'slug':'second','displayName':'Second','baseUrl':'https://8.8.8.8/v1',
                     'apiProtocol':'openai-completions','authMode':'BEARER','apiKey':'k','enabled':true}"""),
            on("POST /llm/connections/{connectionId}/models")
                    .with("connectionId", "${llmConnection}")
                    .body("""
                    {'slug':'second','displayName':'Second','upstreamModelId':'second','enabled':true,
                     'operatedBy':'PROVIDER','pricingMode':'PRICED','per1mInputUsd':1,'per1mOutputUsd':2}"""),
            on("DELETE /llm/connections/{id}").with("id", "${llmConnection}").answers(409, "A model still uses it."),
            on("PATCH /llm/connections/{id}").with("id", "${llmConnection}").body("{'displayName':'Renamed'}"),
            on("POST /llm/connections/{id}/probe").with("id", "${llmConnection}"),
            on("DELETE /llm/models/{id}").with("id", "${llmModel}").answers(409, "The workspace still assigns it."),
            on("PATCH /llm/models/{id}").with("id", "${llmModel}").body("{'displayName':'Renamed'}"),
            on("PUT /llm/models/{id}/capabilities").with("id", "${llmModel}"),
            on("PUT /model-assignments/{purpose}")
                    .with("purpose", "CONVERSATION")
                    .with("dataHandlingTier", "CLOUD")
                    .body("{'enabled':true,'workspaceModelId':'${llmModel}'}"),
            on("PUT /model-assignments/{purpose}")
                    .with("purpose", "PRACTICE_REVIEW")
                    .with("dataHandlingTier", "CLOUD")
                    .body("{'enabled':true,'instanceModelId':'${grantedModel}'}"),
            on("DELETE /model-assignments/{purpose}")
                    .with("purpose", "CONVERSATION")
                    .with("dataHandlingTier", "CLOUD"),
            // Practices
            on("GET /practice-catalog/adoption/{slug}").with("slug", "${catalogPractice}"),
            on("GET /practice-catalog/adoption/groups/{slug}").with("slug", "${catalogGroup}"),
            on("POST /practice-catalog/adoption/{slug}")
                    .with("slug", "${catalogPractice}")
                    .ifMatch("GET /practice-catalog/adoption/${catalogPractice}"),
            on("POST /practice-catalog/adoption/groups/{slug}")
                    .with("slug", "${catalogGroup}")
                    .ifMatch("GET /practice-catalog/adoption/groups/${catalogGroup}"),
            on("DELETE /practice-drafts/proposals/{versionId}").with("versionId", "${proposal}"),
            on("DELETE /practice-drafts/{practiceSlug}").with("practiceSlug", "${draftPractice}"),
            on("PUT /practice-drafts/{practiceSlug}")
                    .with("practiceSlug", "${draftPractice}")
                    .body("{'files':${practiceFiles}}"),
            on("PATCH /practice-drafts/{practiceSlug}/state")
                    .with("practiceSlug", "${draftPractice}")
                    .body("{'state':'ACTIVE','expectedVersionId':'${draftVersion}'}"),
            on("POST /practice-groups").body("""
                    {'slug':'new-group','name':'New group','description':null,'color':null,'icon':null,'position':null,
                     'shownToPeople':true}"""),
            on("PATCH /practice-groups/reorder").body("{'slugs':['${spareGroup}','${group}',${otherGroups}]}"),
            on("DELETE /practice-groups/{groupSlug}").with("groupSlug", "${spareGroup}"),
            on("PATCH /practice-groups/{groupSlug}").body("""
                    {'name':'Renamed','description':null,'color':null,'icon':null,'shownToPeople':true}"""),
            on("DELETE /practice-groups/{groupSlug}/catalog-customization")
                    .with("groupSlug", "${releaseGroup}")
                    .ifMatch("GET /practice-groups/${releaseGroup}"),
            on("PATCH /practice-groups/{groupSlug}/feedback-mode")
                    .body("{'feedbackMode':'OFF','workCopyEnabled':null}"),
            on("PUT /practice-repository").body("{'repositoryItemId':'${repositoryItem}','directory':'practices'}"),
            on("POST /practice-repository/sync").answers(409, "No test fetches the repository."),
            on("PUT /practice-repository/practices/{practiceSlug}/edited-in").body("{'editedIn':'HEPHAESTUS'}"),
            on("POST /practice-trials").body("{'practiceSlug':'${practice}','itemId':'${item}'}"),
            on("POST /practice-trials").body("{'practiceSlug':'${practice}','itemUrl':'${url}'}"),
            on("POST /practice-trials")
                    .body("{'practiceSlug':'${practice}','itemId':'${item}','practiceVersionId':'${proposal}'}"),
            on("POST /practice-trials")
                    .body("{'practiceSlug':'${boardPracticeSlug}','itemId':'${boardItem}','versionId':'${version}'}"),
            on("POST /practices").body("""
                    {'slug':'new-practice','kind':'scm.pull_request','groupSlug':'${group}','position':null,
                     'definition':${practiceDefinition}}"""),
            on("DELETE /practices/{practiceSlug}").with("practiceSlug", "${unusedPractice}"),
            on("PATCH /practices/{practiceSlug}")
                    .body(
                            "{'definition':${practiceDefinition},'expectedVersionId':'${practiceVersion}','placement':{'groupSlug':'${spareGroup}'}}"),
            on("DELETE /practices/{practiceSlug}/catalog-customization")
                    .with("practiceSlug", "${releasePractice}")
                    .ifMatch("GET /practices/releases/${releasePractice}"),
            on("PATCH /practices/{practiceSlug}/feedback-mode").body("{'feedbackMode':'OFF','workCopyEnabled':null}"),
            on("POST /practices/{practiceSlug}/file-check")
                    .body("{'files':${practiceFiles}}")
                    .alike("practiceSlug", "It checks the files of the request. The slug needs no practice yet."),
            on("PATCH /practices/{practiceSlug}/group").body("{'groupSlug':'${spareGroup}','position':0}"),
            on("PUT /practices/{practiceSlug}/group").body("{'groupSlug':'${spareGroup}'}"),
            on("GET /practices/feedback/{feedbackId}/card").with("feedbackId", "${pageFeedback}"),
            on("POST /practices/feedback/{feedbackId}/card/commands")
                    .with("feedbackId", "${pageFeedback}")
                    .body("{'operationId':'${new}','revision':'${cardRevision}','command':'WITHDRAW'}"),
            on("POST /practices/feedback/{feedbackId}/card/commands")
                    .with("feedbackId", "${pageFeedback}")
                    .body("""
                    {'operationId':'${new}','revision':'${cardRevision}','command':'EXCLUDE_PROBLEM',
                     'problemId':'${problem}'}""")
                    .answers(409, "The product does not offer this command yet."),
            on("GET /practices/feedback/{feedbackId}/card/commands/{operationId}")
                    .with("feedbackId", "${pageFeedback}"),
            on("GET /practices/feedback/{feedbackId}/response").with("feedbackId", "${pageFeedback}"),
            on("DELETE /practices/feedback/{feedbackId}/response").with("feedbackId", "${pageFeedback}"),
            on("PUT /practices/feedback/{feedbackId}/response")
                    .with("feedbackId", "${pageFeedback}")
                    .body("{'usefulness':'HELPFUL','resolution':null,'comment':'Thanks'}"),
            on("PUT /practices/releases/{slug}")
                    .with("slug", "${releasePractice}")
                    .body("{'choices':{}}")
                    .ifMatch("GET /practices/releases/${releasePractice}"),
            on("DELETE /practices/releases/{slug}")
                    .with("slug", "${releasePractice}")
                    .ifMatch("GET /practices/releases/${releasePractice}"),
            on("GET /practices/releases/{slug}").with("slug", "${releasePractice}"),
            // Scans, batches and schedules
            on("POST /practices/scans")
                    .body("""
                    {'repositoryItemId':'${repositoryItem}','practiceSlugs':['${scanPractice}'],'budgetUsd':'1',
                     'expectedVersion':null,'ref':null,'reuse':null}""")
                    .given("UPDATE review SET status = 'COMPLETE', completed_at = now() WHERE id = '${runningScan}'")
                    .answers(503, "No test fetches the repository."),
            on("PATCH /practices/scans/{scanId}/status")
                    .with("scanId", "${runningScan}")
                    .body("{'status':'CANCELLED'}"),
            on("GET /practices/scans/{scanId}/report/items").with("practiceSlug", "${scanPractice}"),
            on("GET /practices/scans/{scanId}/report/problems").with("practiceSlug", "${scanPractice}"),
            on("POST /practices/review-batches")
                    .body("{'itemKind':'scm.issue','from':'${windowStart}','to':'${windowEnd}','budgetUsd':null}"),
            on("PATCH /practices/review-batches/{batchId}/status")
                    .body("{'status':'RUNNING'}")
                    .ifMatch("${batchVersion}"),
            on("POST /practices/review-schedules").body("""
                    {'itemKind':'scm.issue','cadence':'WEEKLY','enabled':true,'lookbackDays':7,'budgetUsd':null}"""),
            on("DELETE /practices/review-schedules/{scheduleId}").ifMatch("${scheduleVersion}"),
            on("PATCH /practices/review-schedules/{scheduleId}")
                    .body("{'enabled':false}")
                    .ifMatch("${scheduleVersion}"),
            on("PUT /practices/review-schedules/{scheduleId}").body("""
                    {'itemKind':'scm.pull_request','cadence':'DAILY','enabled':true,'lookbackDays':1,'budgetUsd':null}""").ifMatch("${scheduleVersion}"),
            on("PATCH /practices/review-settings").body("""
                    {'reviewScope':{'people':'ALL','accountIds':[],'repositories':'SELECTED',
                     'selectedRepositories':[{'repositoryItemId':'${repositoryItem}','baseBranches':['main']}]}}""").ifMatch("GET /practices/review-settings"),
            on("PATCH /practices/review-settings").body("""
                    {'reviewScope':{'people':'SELECTED','accountIds':['${member}'],'repositories':'ALL',
                     'selectedRepositories':[]}}""").ifMatch("GET /practices/review-settings"),
            on("PATCH /practices/review-settings")
                    .body("{'generatedPaths':{'${repositoryItem}':['src/generated/**']}}")
                    .ifMatch("GET /practices/review-settings"),
            on("POST /practices/review-settings/scope-preview").body("""
                    {'people':'SELECTED','accountIds':['${member}'],'repositories':'SELECTED',
                     'selectedRepositories':[{'repositoryItemId':'${repositoryItem}','baseBranches':['main']}]}"""),
            on("POST /practices/review-requests").body("{'itemId':'${item}'}"),
            // Review records
            // Staff read what a team was told, and never what one person was told: their ids are those of the team.
            on("GET /practices/reviews/results")
                    .with("reviewId", "${teamReview}")
                    .with("itemId", "${boardItem}")
                    .with("practiceSlug", "${boardPracticeSlug}")
                    .with("groupSlug", "${group}"),
            on("GET /practices/reviews/problems")
                    .with("openOnly", "false")
                    .with("reviewId", "${teamReview}")
                    .with("resultId", "${teamResult}")
                    .with("itemId", "${boardItem}")
                    .with("practiceSlug", "${boardPracticeSlug}")
                    .with("groupSlug", "${group}"),
            on("GET /practices/reviews/feedback/reasons").with("reviewId", "${failedReview}"),
            on("GET /practices/reviews/feedback/reasons").with("itemId", "${failedItem}"),
            on("GET /practices/reviews/tab-counts").with("reviewId", "${teamReview}"),
            on("GET /practices/reviews/tab-counts").with("resultId", "${teamResult}"),
            on("GET /practices/reviews/results/{resultId}").with("resultId", "${teamResult}"),
            on("GET /practices/reviews/results/{resultId}/marks").with("resultId", "${operationalResult}"),
            on("GET /practices/reviews/problems/{problemId}").with("problemId", "${teamProblem}"),
            on("GET /practices/reviews/lineage").with("kind", "ITEM").with("itemId", "${item}"),
            on("GET /practices/reviews/lineage").with("kind", "REVIEW").with("reviewId", "${teamReview}"),
            on("GET /practices/reviews/lineage").with("kind", "RESULT").with("resultId", "${teamResult}"),
            on("GET /practices/reviews/lineage").with("kind", "PROBLEM").with("problemId", "${teamProblem}"),
            on("GET /practices/reviews/lineage").with("kind", "FEEDBACK").with("feedbackId", "${feedback}"),
            on("POST /practices/reviews/feedback/{feedbackId}/decisions")
                    .with("feedbackId", "${feedback}")
                    .body("{'action':'WITHDRAW','note':'It is wrong'}"),
            on("POST /practices/reviews/feedback/{feedbackId}/recheck").with("feedbackId", "${unconfirmedFeedback}"),
            on("POST /practices/reviews/feedback/{feedbackId}/retry")
                    .with("feedbackId", "${failedFeedback}")
                    .answers(409, "The failed post had started, so another one could appear twice."),
            on("POST /practices/reviews/results/{resultId}/marks")
                    .with("resultId", "${operationalResult}")
                    .body("{'kind':'INCORRECT','reason':'It misreads the change'}"),
            on("DELETE /practices/reviews/results/{resultId}/marks/{markId}")
                    .with("resultId", "${operationalResult}")
                    .body("{'reason':'A mistake'}"),
            on("POST /practices/reviews/{reviewId}/cancel").with("reviewId", "${queuedReview}"),
            on("GET /practices/tiles").with("window", "ALL_TIME"),
            // Teams
            on("GET /reviews/{reviewId}").with("reviewId", "${teamReview}"),
            on("GET /reviews/{reviewId}/compare").with("reviewId", "${teamReview}"),
            on("GET /reviews/{reviewId}/results").with("reviewId", "${teamReview}"),
            on("GET /reviews/{reviewId}/discussion").with("reviewId", "${teamReview}"),
            on("POST /reviews/{reviewId}/discussion/questions")
                    .with("reviewId", "${teamReview}")
                    .body("{'text':'Why this one?','requestKey':'${new}'}"),
            on("DELETE /reviews/{reviewId}/discussion/questions/{messageId}").with("reviewId", "${teamReview}"),
            on("POST /admin/team-projects").body("{'name':'Third project','requestKey':'${new}'}"),
            on("DELETE /admin/team-projects/{teamId}").with("teamId", "${spareTeam}"),
            on("DELETE /admin/team-projects/{teamId}/members/{accountId}")
                    .alike("accountId", "The account is no member afterwards, whether or not it was one."),
            on("PUT /admin/team-projects/{teamId}/members/{accountId}").with("accountId", "${admin}"),
            on("POST /admin/team-projects/{teamId}/review-setup")
                    .body("{'practiceIds':['${boardPractice}'],'requestKey':'${new}'}"),
            on("PUT /admin/team-projects/{teamProjectId}/work-end").body("{'endsOn':'2099-01-31','confirm':true}"),
            on("PUT /admin/team-work/retention").body("{'defaultProjectEndsOn':'2099-01-31','confirm':true}"),
            on("GET /team-projects/{teamProjectId}/reviews/{reviewId}/coverage").with("reviewId", "${teamReview}"),
            on("GET /team-projects/{teamProjectId}/decisions").with("problemId", "${teamProblem}"),
            on("POST /team-projects/{teamProjectId}/decisions")
                    .body("{'problemId':'${teamProblem}','state':'ACTED_ON','note':'Done','supersedes':'${decision}'}"),
            on("POST /team-projects/{teamProjectId}/reviews").body("{'versionId':'${version}','setupId':'${setup}'}"),
            on("POST //team-project-joins/{workspaceSlug}").body("{'token':'${joinToken}'}"),
            on("POST //team-project-joins/{workspaceSlug}/preview").body("{'token':'${joinToken}'}"),
            // Editor hosts
            on("GET /host/teams/{teamId}/latest-review").with("source", "${source}"),
            on("GET /host/teams/{teamProjectId}/reviews/{reviewId}").with("reviewId", "${teamReview}"),
            on("POST /host/teams/{teamProjectId}/previews")
                    .body("""
                    {'document':'${document}','kind':'team.board','normalizer':'figma-selection/1',
                     'itemId':'${teamItem}','sourceKey':'${source}','title':'A board'}""")
                    .alike("sourceKey", "The preview shows the document. The key is a mark of the editor."),
            on("POST /host/teams/{teamProjectId}/reviews").body("{'versionId':'${version}'}"),
            on("POST /host/teams/{teamProjectId}/submissions")
                    .body("""
                    {'document':'${document}','kind':'team.board','normalizer':'figma-selection/1',
                     'itemId':'${teamItem}','sourceKey':'${source}','title':'A board','requestKey':'${new}'}""")
                    .alike("sourceKey", "A new version stores the key, which is a mark of the editor."),
            // Conversation
            on("PUT /conversation/read").body("{'at':'2030-01-01T00:00:00Z'}"),
            on("PUT /conversation/entries/{entryId}/vote").body("{'vote':'NOT_HELPFUL'}"),
            on("POST /conversation/turns").body("{'text':'And here?','requestId':'${new}','parentEntryId':'${entry}'}"),
            on("DELETE /conversation/entries/{entryId}").with("entryId", "${ownEntry}"),
            on("POST /conversation/turns").body("""
                    {'text':'And this one?','requestId':'${new}',
                     'anchors':[{'kind':'WORK_ITEM','id':'${teamItem}','revision':'${version}','teamId':'${team}'}]}"""),
            on("PATCH /conversation/turns/{turnId}/status").body("{'status':'STOPPED'}"),
            on("POST /support-shares/turns/{turnId}/preview").body("{'includeText':true}"),
            on("POST /support-shares/turns/{turnId}")
                    .body("{'includeText':true,'recipientAccountId':'${instanceAdmin}','textDigest':'${textDigest}'}"),
            // Public activity
            on("GET //user/public-activity/workspaces/{slug}/onboarding").with("slug", "${workspace}"),
            on("PUT //user/public-activity/workspaces/{slug}/onboarding")
                    .with("slug", "${workspace}")
                    .body("{'visible':true}"),
            on("GET //public/workspaces/{slug}/activity")
                    .with("slug", "${workspace}")
                    .with("repo", "${repo}"),
            on("GET //public/workspaces/{slug}/activity/people/{login}")
                    .with("slug", "${workspace}")
                    .with("login", "${login}"),
            on("GET //public/workspaces/{slug}/activity/people/{login}/work")
                    .with("slug", "${workspace}")
                    .with("login", "${login}"));

    /** The kind of record that an input of this name asks for, where no case says another. */
    static final Map<String, String> KINDS = Map.ofEntries(
            Map.entry("accountId", "member"),
            Map.entry("batchId", "batch"),
            Map.entry("collectionId", "collection"),
            Map.entry("connectionId", "connection"),
            Map.entry("entryId", "entry"),
            Map.entry("feedbackId", "feedback"),
            Map.entry("grantId", "grant"),
            Map.entry("groupSlug", "group"),
            Map.entry("itemId", "item"),
            Map.entry("labelId", "label"),
            Map.entry("login", "login"),
            Map.entry("markId", "mark"),
            Map.entry("messageId", "message"),
            Map.entry("operationId", "operation"),
            Map.entry("practiceSlug", "practice"),
            Map.entry("problemId", "problem"),
            Map.entry("repairId", "repair"),
            Map.entry("repo", "repo"),
            Map.entry("repositoryId", "repository"),
            Map.entry("repositoryItemId", "repositoryItem"),
            Map.entry("resultId", "result"),
            Map.entry("reviewId", "review"),
            Map.entry("scanId", "scan"),
            Map.entry("scheduleId", "schedule"),
            Map.entry("slackChannelId", "channel"),
            Map.entry("source", "source"),
            Map.entry("team", "scmTeamName"),
            Map.entry("teamId", "team"),
            Map.entry("teamProjectId", "team"),
            Map.entry("trialId", "trial"),
            Map.entry("turnId", "turn"),
            Map.entry("url", "url"),
            Map.entry("userId", "user"),
            Map.entry("versionId", "version"));

    /**
     * Inputs that name no record, with the reason: by name on every route, or for one route as {@code route#input}. An
     * entry that ends in {@code *} covers every input that starts with it.
     */
    static final Map<String, String> NO_IDS = Map.ofEntries(
            Map.entry("cursor", "The place in a list where the last page ended."),
            Map.entry("q", "A search text."),
            Map.entry("range", "A period."),
            Map.entry("GET /llm/usage#month", "A month."),
            Map.entry("kind", "The type of a record."),
            Map.entry("itemKind", "The type of a record."),
            Map.entry("status", "A state."),
            Map.entry("changedKey", "The name of a setting."),
            Map.entry("path", "A file path inside the records that the request already names."),
            Map.entry("Idempotency-Key", "The caller's own key for the request."),
            Map.entry("requestKey", "The caller's own key for the request."),
            Map.entry("requestId", "The caller's own key for the request."),
            Map.entry("If-Match", "The version of the record that the request names."),
            Map.entry("If-None-Match", "The version of the record that the request names."),
            Map.entry("name", "A name that the request gives."),
            Map.entry("displayName", "A name that the request gives."),
            Map.entry("channelName", "A name that the request gives."),
            Map.entry("title", "A name that the request gives."),
            Map.entry("description", "A text."),
            Map.entry("text", "A text."),
            Map.entry("note", "A text."),
            Map.entry("note.text", "A text."),
            Map.entry("reason", "A text."),
            Map.entry("comment", "A text."),
            Map.entry("message", "A text."),
            Map.entry("color", "A look."),
            Map.entry("icon", "A look."),
            Map.entry("choices", "An answer from a fixed list for each part of a definition."),
            Map.entry("budgetUsd", "An amount."),
            Map.entry("definition.*", "The text and the settings of a practice."),
            Map.entry("files", "The text of a practice."),
            Map.entry("directory", "A folder name."),
            Map.entry("ref", "A branch or a commit of the repository that the request names."),
            Map.entry("expectedVersion", "A commit of the repository that the request names."),
            Map.entry("reviewScope.selectedRepositories.baseBranches", "A branch of the repository beside it."),
            Map.entry("selectedRepositories.baseBranches", "A branch of the repository beside it."),
            Map.entry("PUT /onboarding/settings#revision", "The version of the settings."),
            Map.entry("POST /practices/feedback/{feedbackId}/card/commands#revision", "The version of the card."),
            Map.entry("POST /practices/feedback/{feedbackId}/card/commands#operationId", "The caller's own key."),
            Map.entry("pageContext", "A text."),
            Map.entry("pagePath", "A page of the app."),
            Map.entry("apiKey", "A secret of the provider."),
            Map.entry("baseUrl", "The address of a provider."),
            Map.entry("upstreamModelId", "The provider's name of a model."),
            Map.entry("dataHandlingNote", "A text."),
            Map.entry("priceNote", "A text."),
            Map.entry("POST /llm/connections#slug", "A name that the request gives."),
            Map.entry("POST /llm/connections/{connectionId}/models#slug", "A name that the request gives."),
            Map.entry("POST /practice-groups#slug", "A name that the request gives."),
            Map.entry("POST /practices#slug", "A name that the request gives."),
            Map.entry(
                    "GET /practice-catalog/adoption/{slug}#slug",
                    "An entry of the instance's catalog, which every workspace shares."),
            Map.entry(
                    "POST /practice-catalog/adoption/{slug}#slug",
                    "An entry of the instance's catalog, which every workspace shares."),
            Map.entry(
                    "GET /practice-catalog/adoption/groups/{slug}#slug",
                    "An entry of the instance's catalog, which every workspace shares."),
            Map.entry(
                    "POST /practice-catalog/adoption/groups/{slug}#slug",
                    "An entry of the instance's catalog, which every workspace shares."),
            Map.entry(
                    "PUT /model-assignments/{purpose}#instanceModelId",
                    "A model of the instance's catalog, which belongs to no workspace."),
            Map.entry("userInput", "The settings of a new connection."),
            Map.entry("GET //public/workspaces/{slug}/activity#slug", "The workspace itself."),
            Map.entry("GET //public/workspaces/{slug}/activity/people/{login}#slug", "The workspace itself."),
            Map.entry("GET //public/workspaces/{slug}/activity/people/{login}/work#slug", "The workspace itself."),
            Map.entry("GET //user/public-activity/workspaces/{slug}/onboarding#slug", "The workspace itself."),
            Map.entry("PUT //user/public-activity/workspaces/{slug}/onboarding#slug", "The workspace itself."),
            Map.entry("PUT /connections/outline/token#token", "A secret of the provider."),
            Map.entry("personalAccessToken", "A secret of the provider."),
            Map.entry("textDigest", "The digest of the text that the preview showed."),
            Map.entry("identityHash", "The digest of the resource that the repair beside it names."),
            Map.entry("GET //auth/login#workspace", "Where the sign-in started. It opens no workspace."),
            Map.entry("POST //workspaces#workspaceSlug", "The name that the request gives to a new workspace."),
            Map.entry(
                    "recipientAccountId",
                    "An instance admin, who belongs to no workspace. SupportShareIntegrationTest covers the choice."),
            Map.entry("document", "The content of a new version."),
            Map.entry("normalizer", "The format of the content."),
            Map.entry("liveLink", "The address of the content in the editor."));

    /**
     * The values of the seed that a request needs and that name no record. An input that takes one is in {@link
     * #NO_IDS}.
     */
    static final Set<String> TEXTS = Set.of(
            "batchVersion",
            "cardRevision",
            "catalogGroup",
            "catalogPractice",
            "document",
            "instanceAdmin",
            "onboardingRevision",
            "otherGroups",
            "practiceDefinition",
            "practiceFiles",
            "repairHash",
            "scheduleVersion",
            "textDigest",
            "windowEnd",
            "windowStart");

    /**
     * Routes that take a workspace or a record of one, and that the sweep does not send, with the reason. This is work
     * that is left, not an exemption: {@code docs/contributor/workspace-context.mdx} says when a route may stand here.
     */
    static final Map<String, String> NOT_SENT = Map.ofEntries(
            Map.entry("GET /conversation/events", "A stream, which never ends an answer."),
            Map.entry("GET /sync/events", "A stream, which never ends an answer."),
            Map.entry("POST /members/assign", "Not covered yet."),
            Map.entry("GET /context-echo", "A test controller."),
            Map.entry("GET /scoped-test/echo", "A test controller."),
            Map.entry("GET /personal-test/echo", "A test controller."),
            Map.entry(
                    "DELETE /repositories/stopped/{repositoryItemId}",
                    "Only a workspace on GitLab has a stopped project, and this pair is on GitHub."
                            + " WorkspaceControllerIntegrationTest asks for the one of another workspace."));

    /**
     * Routes outside {@code /workspaces/{workspaceSlug}} that name no workspace, by the start of their path, with the
     * reason. An entry speaks for no route whose path or input says that it takes a workspace, except below {@code
     * /admin/}.
     */
    static final Map<String, String> OF_NO_WORKSPACE = Map.ofEntries(
            Map.entry("/admin/", "An instance admin, who acts on every workspace."),
            Map.entry("/user", "The caller's own records, from every workspace."),
            Map.entry("/product-feedback/", "The caller's own feedback about the product."),
            Map.entry("/auth/", "Sign-in, which comes before a workspace."),
            Map.entry("/mcp/oauth/", "Sign-in of a tool, which comes before a workspace."),
            Map.entry("/host/", "Sign-in of a device, which comes before a workspace."),
            Map.entry(
                    "/oauth/callback/",
                    "The answer of a provider. The state that the server signed names the workspace."),
            Map.entry("/github-installations/", "An installation that no workspace holds yet."),
            Map.entry("/workspaces", "The start of a workspace."),
            Map.entry("/public/usage/", "Numbers of the whole instance."),
            Map.entry("/notifications/unsubscribe/", "The token names one recipient."),
            Map.entry("/browser-faults", "A fault of the app in the browser."),
            Map.entry("/audited-request-check/", "A test controller."));

    private static final String SETTINGS = "Settings, which name no record.";
    private static final String NUMBERS = "Numbers, which name no record.";
    private static final String CATALOG = "The instance's catalog, which every workspace shares.";

    /** Reads whose answer names nothing of the workspace, so the sweep has no control on them, with the reason. */
    static final Map<String, String> NOTHING_TO_SEE = Map.ofEntries(
            Map.entry("GET //user/public-activity/workspaces/{slug}/onboarding", SETTINGS),
            Map.entry("GET /public-activity", SETTINGS),
            Map.entry("GET /members/me", "The caller's own role."),
            Map.entry("GET /connections/outline/token", SETTINGS),
            Map.entry("GET /practices/reviews/{reviewId}/feedback-checks", NUMBERS),
            Map.entry("GET /passkey-policy", SETTINGS),
            Map.entry("GET /llm/settings", SETTINGS),
            Map.entry("GET /admin/team-work/retention", SETTINGS),
            Map.entry("GET /admin/team-projects/{teamProjectId}/work-end", SETTINGS),
            Map.entry("GET /practices/feedback-modes", NUMBERS),
            Map.entry("GET /practices/tiles", NUMBERS),
            Map.entry("GET /practices/reviews/tab-counts", NUMBERS),
            Map.entry("GET /practices/reviews/timing", NUMBERS),
            Map.entry("GET /practices/reviews/feedback/locations", NUMBERS),
            Map.entry("GET /practices/reviews/feedback/reasons", NUMBERS),
            Map.entry("GET /config-audit/count", NUMBERS),
            Map.entry("GET /llm/usage", NUMBERS),
            Map.entry("GET /sync/progress", NUMBERS),
            Map.entry("GET /practices/reviews/health", "Faults of the workspace by code, with numbers."),
            Map.entry("GET /practices/definition-options", "The same choices in every workspace."),
            Map.entry("GET /practice-catalog/adoption", CATALOG),
            Map.entry("GET /practice-catalog/adoption/{slug}", CATALOG),
            Map.entry("GET /practice-catalog/adoption/groups/{slug}", CATALOG),
            Map.entry("GET /repositories/selection", "Only a workspace on GitLab has a selection."),
            Map.entry("GET /repositories/stopped", "Only a workspace on GitLab has stopped projects."),
            Map.entry(
                    "GET /slack/channels/candidates",
                    "Slack's answer, which no test asks for, with the consent state of each channel."),
            Map.entry("GET /slack/scopes", "Slack's answer, which no test asks for."));

    /**
     * Writes that keep an id of the other workspace in a row of their own, where an unknown id leaves none, with the
     * reason. Their answers are still equal.
     */
    static final Map<String, String> KEEPS_THE_ID = Map.of(
            "DELETE /admin/team-projects/{teamId}/members/{accountId}",
            "The account may not join the team by its link, whether or not it was a member. No answer shows this.");

    static List<Case> of(String route) {
        return CASES.stream().filter(one -> one.route().equals(route)).toList();
    }

    static Set<String> routes() {
        return CASES.stream().map(Case::route).collect(Collectors.toCollection(TreeSet::new));
    }
}
