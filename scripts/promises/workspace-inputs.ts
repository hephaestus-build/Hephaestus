/**
 * What each input of a workspace's operations can name. A new operation needs no entry here. A new input whose name
 * says nothing yet fails `vp run gate:promise-inputs` until this file says what it names, or why it names nothing.
 */
import { inputsOf, OPERATIONS, type Input, type Operation } from "./api-description.ts";

/** The kind of thing that an input of this name holds, unless `AT` says another. The kinds are those of `everyRecordWithClient`. */
const KIND: Readonly<Record<string, string>> = {
	accountId: "account",
	accountIds: "account",
	accountKey: "accountKey",
	caseId: "caseRef",
	conversation: "conversation",
	actorId: "owner",
	batchId: "batch",
	callId: "call",
	connectionId: "connection",
	entityId: "practiceId",
	entryId: "entry",
	expectedVersionId: "practiceVersion",
	feedbackId: "feedback",
	findingVersion: "findingVersion",
	grantId: "grant",
	generatedPaths: "repositoryItem",
	groupSlug: "group",
	itemId: "item",
	itemUrl: "address",
	jobId: "job",
	login: "login",
	nameWithOwner: "project",
	parentEntryId: "entry",
	parentItemId: "repositoryItem",
	person: "personKey",
	personKey: "personKey",
	place: "placeKey",
	programId: "program",
	step: "step",
	practiceIds: "practiceId",
	practiceSlug: "practice",
	practiceVersionId: "practiceVersion",
	practiceVersion: "practiceVersion",
	problemId: "problem",
	questionId: "question",
	repo: "project",
	repositoryItemId: "repositoryItem",
	requiredConnectionIds: "connection",
	checkId: "result",
	reviewId: "review",
	scheduleId: "schedule",
	setupId: "setup",
	slugs: "group",
	source: "source",
	sourceKey: "source",
	team: "placeKey",
	trialId: "trial",
	turnId: "turn",
	url: "address",
	userId: "user",
	workspaceModelId: "model",
	workspaceSlug: "workspace",
};

/** The kinds below a part of the API, where the same name means another thing. The first entry that fits counts. */
const AT: readonly [route: RegExp, kinds: Readonly<Record<string, string>>][] = [
	[/^\/(?:public|user)\//u, { slug: "workspace" }],
	[/^\/work\/gitlab\/groups\//u, { id: "groupAtProvider" }],
	[/^\/work\/gitlab\/projects\//u, { id: "projectRow" }],
	[/^\/work\/gitlab\//u, { group: "groupAtProvider", project: "projectRow" }],
	[/^\/work\/github\/repositories\//u, { id: "projectRow" }],
	[
		/^\/work\/github\//u,
		{
			id: "groupAtProvider",
			organization: "groupAtProvider",
			repository: "projectRow",
			team: "groupAtProvider",
		},
	],
	[
		/^\/work\/(?:items|counts)$/u,
		{
			// A subgroup, by the number of its row. The connected group itself has no such row.
			group: "groupAtProvider",
			project: "projectRow",
			repository: "projectRow",
			team: "groupAtProvider",
		},
	],
	[/^\/learning\/outcomes\/order$/u, { from: "competency", to: "competency" }],
	[
		/^\/learning\/entries\/\{key\}\/helped-by$/u,
		{ key: "competency", from: "learningEntry", to: "learningEntry" },
	],
	[
		/^\/learning\/entries(?:\/|$)/u,
		{
			key: "learningEntry",
			helpsWith: "competency",
			from: "competency",
			to: "competency",
			itemId: "item",
		},
	],
	[/^\/learning\/outcomes\//u, { key: "competency" }],
	[/^\/reviews\/findings$/u, { entry: "learningEntry" }],
	[/^\/learning\/releases\//u, { key: "learningEntry" }],
	[/^\/plans\/goals(?:\/|$)/u, { id: "goal", outcome: "competency" }],
	[/^\/integration-apps\//u, { id: "appRegistration" }],
	[/^\/connections$/u, { connectionId: "reconnect" }],
	[/^\/connections\//u, { id: "connection", groupId: "groupAtProvider" }],
	[/^\/conversations\//u, { id: "conversation" }],
	[/^\/calibration\/setting$/u, { id: "caseRef" }],
	[
		/^\/calibration\//u,
		{
			account: "owner",
			cases: "caseRef",
			practices: "practice",
			sourceRun: "workRun",
			run: "workRun",
			runs: "workRun",
		},
	],
	[
		/^\/runs(?:\/|$)/u,
		{ run: "workRun", id: "runTarget", path: "workDetail", reviewId: "workReview" },
	],
	[
		/^\/my-reviews\//u,
		{ review: "review", run: "personalRun", path: "personalDetail", target: "personalTarget" },
	],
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
	[/^\/members$/u, { team: "groupAtProvider" }],
	[
		/^\/host\//u,
		{
			boardKey: "boardKey",
			practiceIds: "boardPractice",
			reviewId: "boardReview",
			checkId: "boardResult",
			sourceKey: "boardKey",
			versionId: "boardVersion",
		},
	],
	// The calls of a personal review stay with its person.
	[/^\/evaluation\/traces\/reviews\/\{reviewId\}\/calls\/\{/u, { reviewId: "workReview" }],
	[/^\/my-reviews\/\{reviewId\}\/calls\/\{callId\}$/u, { callId: "privateCall" }],
	[/^\/practices\/feedback\/\{/u, { feedbackId: "feedbackOnPage" }],
	// An owner reads there what a review says of the work, and never what one person was told.
	[
		/^\/(?:practices\/reviews\/(?:checks|problems|tab-counts)|evaluation\/traces\/lineage)/u,
		{
			problemId: "workProblem",
			checkId: "workResult",
			reviewId: "workReview",
		},
	],
];

/** Inputs that name no thing of a workspace, by the reason. An entry with a route counts only there. */
const NAMES_NOTHING: Readonly<Record<string, readonly string[]>> = {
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
		"doneWhen",
		"draft",
		"fileName",
		"files",
		"icon",
		"instructions",
		"instruction",
		"find",
		"replacement",
		"GET /conversations/search query",
		"liveLink",
		"message",
		"name",
		"note",
		"normalizer",
		"page",
		"pagePath",
		"priceNote",
		"q",
		"question",
		"reason",
		"summary",
		"svg",
		"text",
		"title",
		"webAddress",
		"words",
		"PATCH /practices/reviews/disputes/{disputeId} statement",
		"POST /llm/connections slug",
		"POST /llm/connections/{connectionId}/models slug",
		"POST /learning/entries key",
		"POST /practice-groups slug",
		"POST /practices slug",
	],
	"The name of a label or the title of a milestone. Work of each workspace can have the same.": [
		"label",
		"GET /work/github/insights milestone",
		"GET /work/github/issues milestone",
		"GET /work/github/pull-requests milestone",
		"GET /work/gitlab/insights milestone",
		"GET /work/gitlab/issues milestone",
		"GET /work/gitlab/merge-requests milestone",
	],
	"A choice from a list, or a type of work.": [
		"PUT /action-settings/{tool}/{action} action",
		"DELETE /action-settings/{tool}/{action} action",
		"answered",
		"role",
		"sort",
		"by",
		"changedKey",
		"choices",
		"op",
		"mode",
		"state",
		"event",
		"rule",
		"PATCH /practices/reviews/disputes/{disputeId} optionKey",
		"zone",
		"followed",
		"itemKind",
		"kind",
		"state",
		"status",
		"tool",
		"type",
		"unlinked",
	],
	"A place in a list or a period.": ["cursor", "month", "at", "from", "to", "olderThan"],
	"The caller's own key for the request.": ["Idempotency-Key", "requestId", "requestKey"],
	"The version of the thing that the request names.": [
		"If-Match",
		"If-None-Match",
		"bindingRevision",
		"draftRevision",
		"expectedRevision",
		"expectedSetting",
		"expectationVersion",
		"generation",
		"POST /calibration/setting revision",
		"PUT /calibration/test-cases/{caseId}/expectation revision",
		"replacesId",
		"DELETE /admin/plans/programs/{programId} revision",
		"PATCH /integration-apps/{id} version",
		"DELETE /connections/{connectionId}/channels/{nativeId} version",
		"DELETE /connections/{connectionId}/collections/{nativeId} version",
		"DELETE /connections/{connectionId}/projects/{nativeId} version",
		"DELETE /connections/{connectionId}/repositories/{nativeId} version",
		"DELETE /admin/plans/programs/{programId}/contact revision",
		"PATCH /admin/plans/programs/{programId}/status revision",
		"POST /conversation/turns revision",
		"PUT /admin/plans/programs/{programId}/audience revision",
		"PUT /admin/plans/programs/{programId}/contact revision",
		"PUT /admin/plans/programs/{programId}/draft revision",
		"PUT /onboarding/settings revision",
		"PUT /plans/goals/{id} revision",
	],
	"A secret or an address of a provider, or its name for a model.": [
		"POST /integration-apps clientId",
		"POST /integration-apps clientSecret",
		"POST /integration-apps nativeAppId",
		"POST /integration-apps optionalScopes",
		"POST /integration-apps serverUrl",
		"POST /integration-apps signingSecret",
		"PATCH /integration-apps/{id} clientSecret",
		"PATCH /integration-apps/{id} optionalScopes",
		"PATCH /integration-apps/{id} signingSecret",
		"accessToken",
		"apiKey",
		"baseUrl",
		"token",
		"upstreamModelId",
	],
	"The words of the admin on their own case.": [
		"POST /calibration/test-cases note",
		"PUT /calibration/test-cases/{caseId}/note note",
		"PUT /calibration/test-cases/{caseId}/expectation why",
	],
	"A digest of what the caller has seen.": ["identityHash", "offeredTag", "textDigest"],
	"The version of the words that the caller has seen.": ["wordingVersion"],
	"A place inside the item that the request names.": [
		"part",
		"GET /work/figma/files/{itemId} partKey",
		"GET /work/figma/files/{itemId} partType",
		"POST /learning/entries partKey",
		"POST /learning/entries partType",
		"PUT /learning/entries/{key}/draft partKey",
		"PUT /learning/entries/{key}/draft partType",
	],
	"The provider issues the code for one sign-in.": [
		"POST /connections/{connectionId}/figma/access/return code",
	],
	"A place inside the repository that the request names.": [
		"baseBranches",
		"directory",
		"expectedVersion",
		"path",
		"ref",
	],
	"The instance's catalog or an instance admin: every workspace has the same.": [
		"recipientAccountId",
		"GET /learning/catalog/{key} key",
		"POST /learning/catalog/{key} key",
	],
};

/** Inputs that name a thing which no test here can make yet, by the reason. This is work that is left. */
const NOT_COVERED: Readonly<Record<string, readonly string[]>> = {
	"This suite has no Figma file, selection or version.": [
		"POST /connections/{connectionId}/figma/access/files fileKey",
		"GET /connections/{connectionId}/figma/check scope",
		"POST /connections/{connectionId}/figma/selections scope",
		"DELETE /connections/{connectionId}/figma/selections/{selection} selection",
		"GET /work/figma/files/{itemId} version",
	],
	"The server of this suite runs without Outline.": [
		"collection",
		"nativeId",
		"GET /work/outline/documents/{itemId}/comparison from",
		"GET /work/outline/documents/{itemId}/comparison to",
	],
	"No reader here has disputed an answer or a finding.": [
		"disputeId",
		"POST /practices/reviews/disputes target",
		"PATCH /practices/reviews/disputes/{disputeId} people",
		"PATCH /practices/reviews/disputes/{disputeId} withdrawnFindings",
		"PATCH /practices/reviews/disputes/{disputeId} findingVersion",
	],
	"No test connects a Slack channel yet.": ["channel", "channelId", "nativeIds"],
	"Only an event of a provider that the server could not process leaves one behind.": [
		"POST /failed-events/{id}/replays id",
		"PUT /failed-events/{id}/closure id",
		"DELETE /failed-events/{id}/closure id",
	],
	"Every model of the instance here is open to every workspace.": ["instanceModelId"],
	"No workspace here has a workflow package. PracticeWorkflowRoutesIntegrationTest asks for one of another workspace.":
		[
			"practiceKey",
			"shared",
			"workflowVersionId",
			"workflow",
			"POST /calibration/adopt expectedActive",
			"POST /calibration/adopt version",
			"POST /calibration/edit version",
			"POST /calibration/tryVersion version",
			"POST /calibration/workflow version",
			"GET /calibration/tests version",
			"POST /calibration/tests version",
			"PUT /practice-drafts/{practiceSlug} practices",
		],
	"This suite does not open a workflow conversation.": ["conversationId"],
	"This suite has no Outline collection or group.": [
		"GET /work/outline/collections/{id}/members id",
		"GET /work/outline/groups/{id}/members id",
	],
	"The two accounts have no saved notes.": ["DELETE /notes/{id} id", "PUT /notes/{id} id"],
	"A workspace runs one trial at a time, and no trial here ends.": [
		"POST /practice-trials practiceVersionId",
	],
	"A workspace that has an owner takes no other one from an instance admin.": [
		"POST /members/owner accountId",
	],
	"Only an action whose result the provider never told leaves one behind.": ["actionId"],
	"It needs a provider that refused to give something back.": ["cleanupId"],
	"Only a result about no person and no team takes one, and no review here ends in such a result.":
		["markId"],
	"No comment here goes out through the feedback plan of a piece of work.": ["sendKey"],
};

/** Reads that answer the same for a thing of the own workspace, so that they show nothing here, by the reason. */
export const NO_CONTROL: Readonly<Record<string, RegExp>> = {
	"No workspace here has a workflow package, so no saved case has a test.":
		/\/calibration\/(?:cases\/\{caseId\}\/reports query practiceVersion|tests query cases)$/u,
	"The workspace has no Outline connection or document revisions.":
		/\/work\/outline\/documents\/\{itemId\}(?:\/comparison)? path itemId$/u,
	"The connection of the workspace is to another tool, and only the tool of the address answers there.":
		/\/connections\/\{connectionId\}\/(?:channels|collections|opt-outs|repositories\/)\S* path connectionId$/u,
	"The workspace has no Slack connection. slack-channels-stay-in-their-workspace.test.ts asks where two have one.":
		/\/work\/slack\/(?:memberships query person|threads\/\{itemId\}(?:\/messages)? path itemId)$/u,
	"The item of this suite is no submitted board.":
		/\/work\/figma\/boards\/\{itemId\} path itemId$/u,
	"The workspace gets its work from GitLab, so it has no organization, team, account or repository on GitHub.":
		/\/work\/(?:(?:items|counts) query (?:repository|team)|github\/(?:memberships query person|(?:organizations|teams)\/\{id\}\/members path id|repositories\/\{id\}\/access path id|(?:insights|issues|pull-requests) query (?:organization|repository|team)|(?:issues|pull-requests)\/\{itemId\} path itemId))$|\/members query team$/u,
	"The work of this suite is a merge request, and an issue has another address.":
		/\/work\/gitlab\/issues\/\{itemId\} path itemId$/u,
	"A general review comment has no inline discussion to open for the problem.":
		/\/practices\/checks\/\{checkId\}\/evidence\/\{piece\} query problemId$/u,
	"An owner reads the same with one of ours and with none, so this test does not show that the filter works.":
		/\/practices\/reviews\/(?:feedback(?:\/locations)? query (?:group|practice)Slug|feedback\/reasons query)|\/practices\/items\/\{itemId\}\/reviews path itemId/u,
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
