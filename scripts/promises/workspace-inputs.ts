/**
 * What each input of a workspace's operations can name. A new operation needs no entry here. A new input whose name
 * says nothing yet fails `vp run gate:promise-inputs` until this file says what it names, or why it names nothing.
 */
import { inputsOf, OPERATIONS, type Input, type Operation } from "./api-description.ts";

/** The kind of thing that an input of this name holds, unless `AT` says another. The kinds are those of `everyRecordWithClient`. */
const KIND: Readonly<Record<string, string>> = {
	accountId: "account",
	accountIds: "account",
	actorId: "owner",
	batchId: "batch",
	connectionId: "connection",
	entityId: "team",
	entryId: "entry",
	expectedVersionId: "practiceVersion",
	failedPractice: "practice",
	feedbackId: "feedback",
	grantId: "grant",
	generatedPaths: "repositoryItem",
	groupSlug: "group",
	itemId: "item",
	itemUrl: "address",
	jobId: "job",
	labelId: "label",
	login: "login",
	milestone: "milestone",
	nameWithOwner: "project",
	parentEntryId: "entry",
	planId: "plan",
	practiceIds: "practiceId",
	practiceSlug: "practice",
	practiceVersionId: "practiceVersion",
	problemId: "problem",
	repo: "project",
	repositoryId: "repository",
	repositoryItemId: "repositoryItem",
	requiredConnectionIds: "connection",
	resultId: "result",
	reviewId: "review",
	scheduleId: "schedule",
	setupId: "setup",
	slugs: "group",
	source: "source",
	sourceKey: "source",
	stepId: "step",
	team: "teamNameAtProvider",
	teamId: "team",
	teamProjectId: "team",
	trialId: "trial",
	turnId: "turn",
	url: "address",
	userId: "user",
	versionId: "version",
	workspaceModelId: "model",
	workspaceSlug: "workspace",
};

/** The kinds below a part of the API, where the same name means another thing. The first entry that fits counts. */
const AT: readonly [route: RegExp, kinds: Readonly<Record<string, string>>][] = [
	[/^\/(?:public|user)\//u, { slug: "workspace" }],
	[/^\/team-project-joins\//u, { token: "joinToken" }],
	[/^\/teams\//u, { id: "teamAtProvider", teamId: "teamAtProvider" }],
	[/^\/connections\//u, { id: "connection" }],
	[/^\/llm\/connections\//u, { id: "modelConnection", connectionId: "modelConnection" }],
	[/^\/llm\/models\//u, { id: "model" }],
	[
		/^\/practice-trials\//u,
		{ caseRef: "caseRef", comparisonId: "comparisonId", practiceVersionIds: "practiceVersion" },
	],
	[/^\/practice-drafts\/proposals\//u, { versionId: "practiceVersion" }],
	[
		/^\/practice-drafts\//u,
		{
			baseVersionId: "draftVersion",
			practiceSlug: "draft",
			expectedVersionId: "draftVersion",
			versionId: "draftVersion",
		},
	],
	[/^\/practices\/\{practiceSlug\}\/(?:workflow|use)$/u, { versionId: "practiceVersion" }],
	[/^\/members$/u, { team: "teamAtProvider" }],
	[/^\/conversation\/turns$/u, { id: "board", revision: "version" }],
	// Without a team in the path, the work is the member's own.
	[
		/^\/host\/(?!teams\/)/u,
		{
			practiceIds: "ownBoardPractice",
			reviewId: "ownBoardReview",
			source: "ownBoardSource",
			sourceKey: "ownBoardSource",
			versionId: "ownBoardVersion",
		},
	],
	[/^\/host\//u, { itemId: "board", reviewId: "teamReview" }],
	[/^\/team-projects\//u, { reviewId: "teamReview" }],
	[/^\/reviews\//u, { reviewId: "teamReview" }],
	// The steps of a personal review stay with its person.
	[/^\/practices\/reviews\/\{reviewId\}\/steps\/\{/u, { reviewId: "teamReview" }],
	[/^\/practices\/feedback\/practice-page\/seen$/u, { ids: "feedbackOnPage" }],
	[/^\/practices\/feedback\/\{/u, { feedbackId: "feedbackOnPage" }],
	// An owner reads there what a team was told, and never what one person was told.
	[
		/^\/practices\/reviews\/(?:results|problems|lineage|tab-counts)/u,
		{
			practiceSlug: "boardPractice",
			problemId: "teamProblem",
			resultId: "teamResult",
			reviewId: "teamReview",
		},
	],
];

/** Inputs that name no thing of a workspace, by the reason. An entry with a route counts only there. */
const NAMES_NOTHING: Readonly<Record<string, readonly string[]>> = {
	"The expected answer identifies the change to take back within the feedback named in the path.": [
		"DELETE /practices/feedback/{feedbackId}/answer/{answerId} answerId",
	],
	"The person's own words, a name or a look for something new.": [
		"budgetUsd",
		"channelName",
		"color",
		"comment",
		"dataHandlingNote",
		"definition",
		"description",
		"displayName",
		"document",
		"draft",
		"files",
		"icon",
		"instructions",
		"liveLink",
		"message",
		"name",
		"note",
		"normalizer",
		"pageContext",
		"pagePath",
		"priceNote",
		"q",
		"reason",
		"text",
		"title",
		"POST /llm/connections slug",
		"POST /llm/connections/{connectionId}/models slug",
		"POST /practice-groups slug",
		"POST /practices slug",
	],
	"A choice from a list, or a type of work.": [
		"sort",
		"changedKey",
		"choices",
		"itemKind",
		"kind",
		"status",
	],
	"A place in a list or a period.": ["cursor", "month"],
	"The caller's own key for the request.": ["Idempotency-Key", "requestId", "requestKey"],
	"The version of the thing that the request names.": [
		"If-Match",
		"If-None-Match",
		"bindingRevision",
		"DELETE /admin/mentoring-plans/{planId} revision",
		"DELETE /admin/mentoring-plans/{planId}/contact revision",
		"PATCH /admin/mentoring-plans/{planId}/status revision",
		"PUT /admin/mentoring-plans/{planId}/audience revision",
		"PUT /admin/mentoring-plans/{planId}/contact revision",
		"PUT /admin/mentoring-plans/{planId}/draft revision",
		"PUT /onboarding/settings revision",
	],
	"A secret or an address of a provider, or its name for a model.": [
		"accessToken",
		"apiKey",
		"baseUrl",
		"token",
		"upstreamModelId",
	],
	"The words of the admin on their own case.": [
		"POST /practice-trials/cases note",
		"PUT /practice-trials/cases/{caseRef}/note note",
	],
	"A digest of what the caller has seen.": ["identityHash", "textDigest"],
	"A count that the caller has seen.": ["versionsEndedNow", "versionsShortened"],
	"The version of the words that the caller has seen.": ["wordingVersion"],
	"A place inside the repository that the request names.": [
		"baseBranches",
		"directory",
		"expectedVersion",
		"path",
		"ref",
	],
	"The instance's catalog or an instance admin: every workspace has the same.": [
		"recipientAccountId",
		"GET /practice-catalog/adoption/{slug} slug",
		"POST /practice-catalog/adoption/{slug} slug",
		"GET /practice-catalog/adoption/groups/{slug} slug",
		"POST /practice-catalog/adoption/groups/{slug} slug",
		"DELETE /practices/releases/{slug} slug",
		"GET /practices/releases/{slug} slug",
		"POST /practices/releases/{slug}/preview slug",
		"PUT /practices/releases/{slug} slug",
	],
};

/** Inputs that name a thing which no test here can make yet, by the reason. This is work that is left. */
const NOT_COVERED: Readonly<Record<string, readonly string[]>> = {
	"The server of this suite runs without Outline.": ["collectionId"],
	"No test connects a Slack channel yet.": ["slackChannelId"],
	"Only an event of a provider that the server could not process leaves one behind.": [
		"POST /failed-events/{id}/replays id",
	],
	"Every model of the instance here is open to every workspace.": ["instanceModelId"],
	"No workspace here has a workflow package. PracticeWorkflowRoutesIntegrationTest asks for one of another workspace.":
		["practiceKey", "shared", "workflowVersionId"],
	"A workspace runs one trial at a time, and no trial here ends.": [
		"POST /practice-trials practiceVersionId",
		"POST /practice-trials versionId",
	],
	"A workspace that has an owner takes no other one from an instance admin.": [
		"POST /members/owner accountId",
	],
	"It needs a provider that refused to give something back.": ["cleanupId", "stopReceipt"],
	"Only a result about no person and no team takes one, and no review here ends in such a result.":
		["markId"],
};

/** Reads that answer the same for a thing of the own workspace, so that they show nothing here, by the reason. */
export const NO_CONTROL: Readonly<Record<string, RegExp>> = {
	"The workspace has no public page.": /^GET \/(?:public|user\/public-activity)\//u,
	"The person has no activity at the provider.":
		/\/activity\/people\/\{userId\}\S* (?:query (?:repo|team)|path userId)$/u,
	"An owner reads the same with one of ours and with none, so this test does not show that the filter works.":
		/\/practices\/reviews\/(?:(?:results|problems) query (?:item|practice|group|result)|tab-counts query resultId|feedback(?:\/locations)? query (?:group|practice)Slug|feedback\/reasons query)|\/practices\/items\/\{itemId\}\/reviews path itemId/u,
	"The workspace has no review of a repository and no removal at the provider.":
		/\/practices\/reviews\/\{reviewId\}\/report\S* (?:query practiceSlug|path reviewId)|\/provider-resource-cleanup path connectionId/u,
};

const HERE = "/workspaces/{workspaceSlug}";

/** The kind of thing that `input` names, or the reason why no request asks for one. Neither, if this file says nothing. */
function named(
	{ method, route }: Operation,
	input: Input,
): { kind: string | undefined; reason: string | undefined } {
	const path = route.replace(HERE, "");
	const steps = input.name.replaceAll("{}", "").split(".");
	const last = steps.at(-1) ?? "";
	const names = [`${method} ${path} ${last}`, ...steps];
	const reason = Object.entries({ ...NAMES_NOTHING, ...NOT_COVERED }).find(([, inputs]) =>
		names.some((name) => inputs.includes(name)),
	)?.[0];
	const kind = AT.find(([at, kinds]) => at.test(path) && last in kinds)?.[1][last] ?? KIND[last];
	// An entry for the whole input or for what holds it says more than the last part of its name.
	const says = [names[0], ...steps.slice(0, -1)].some((name) =>
		Object.values({ ...NAMES_NOTHING, ...NOT_COVERED }).some((inputs) =>
			inputs.includes(name ?? ""),
		),
	);
	return says ? { kind: undefined, reason } : { kind, reason };
}

/** The operations of one workspace. An instance admin acts on every workspace, so those below `/admin` are not here. */
export const inAWorkspace = OPERATIONS.filter(
	({ route }) =>
		!route.startsWith("/admin/") && /\{workspaceSlug\}|\/workspaces\/\{slug\}/u.test(route),
);
export const keyOf = (operation: Operation, input: Input) =>
	`${operation.name} ${input.in} ${input.name}`;

/** Each input that names a thing, with the kind of thing. */
export const inputs = new Map(
	inAWorkspace.flatMap((operation) =>
		inputsOf(operation).flatMap((input) => {
			const { kind } = named(operation, input);
			return kind === undefined
				? []
				: [[keyOf(operation, input), { operation, input, kind }] as const];
		}),
	),
);

/** The inputs of `operations` about which this file says nothing. */
export function unnamedInputs(operations: readonly Operation[]): string[] {
	return operations.flatMap((operation) =>
		inputsOf(operation)
			.filter((input) => {
				const { kind, reason } = named(operation, input);
				return kind === undefined && reason === undefined;
			})
			.map((input) => keyOf(operation, input)),
	);
}
