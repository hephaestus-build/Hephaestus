/**
 * The synthetic workspace that the user-guide screenshots show. Every person, repository and piece of
 * work here is invented; the practice and group names come from the shipped catalog, so the screens
 * show what a new workspace adopts.
 */
import { HttpResponse, http } from "msw";
import { handlers as overviewHandlers } from "./areas/overview";
import { focusedCourses, previewWorkspaces } from "./areas/workspace-list";

import type {
	ConnectionSyncStatus,
	AvailableLlmModel,
	ConsentStatus,
	Conversation,
	CatalogPracticeRelease,
	CurrentUserView,
	CursorPageDtoConversationEntry,
	IntegrationCatalogEntry,
	ItemRef,
	ModelAssignment,
	OffsetPageDtoReviewFeedback,
	PracticeGroupStanding,
	PracticeItemTypeOption,
	PracticePageFeedback,
	PracticeProfileOverview,
	PracticeProposal,
	PracticeStanding,
	PracticeStandingResult,
	ReviewedPractice,
	WorkOptions,
	Workspace,
	WorkspaceMembership,
	WorkspaceOnboarding,
} from "@/api/types.gen";
import { entry } from "@/areas/mentor/conversation/fixtures";
import {
	catalogGroup,
	catalogPractice,
	catalogPracticeDefinition,
} from "@/areas/practices/admin/catalog/fixtures";
import { releaseProposal } from "@/areas/practices/admin/practices/fixtures";
import { buildFeedbackModeFixture } from "@/areas/practices/admin/practices/practice-feedback-mode/fixtures";
import type { Wire } from "@/lib/dates";
import { ITEM_KIND, itemKindLabel } from "@/lib/item-kinds";
import { currentUser } from "@/mocks/fixtures/auth";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import {
	catalogOrigin,
	mockPracticeDefinitionOptions,
	MOCK_SOURCE_CONTRACT,
} from "@/mocks/fixtures/practice";
import { ownMembership } from "@/mocks/fixtures/workspaces";

import {
	NOW,
	WORKSPACE,
	daysAgo,
	harbourCourse,
	minutesAgo,
	orbitCourse,
	story,
} from "#screenshot-story";

const { alex } = story.people;
const { retries, paging, metrics, cache } = story.work;

// The shared fixture's avatar is a real person's picture.
const { avatarUrl: _realAvatar, ...sharedUser } = currentUser;
const reader: CurrentUserView = {
	...sharedUser,
	id: alex.id,
	username: alex.login,
	displayName: alex.name,
	primaryEmail: "alex@example.com",
	profileUrl: `https://github.com/${alex.login}`,
	appRole: "USER",
	roles: ["ROLE_USER"],
	gitProviderId: "1001",
	linkedProviders: [{ type: "GITHUB", serverUrl: "https://github.com" }],
};

function result(
	item: Wire<ItemRef>,
	outcome: PracticeStandingResult["outcome"],
	title: string,
	deliveredFeedback: string | null = null,
): Wire<PracticeStandingResult> {
	return {
		deliveredFeedback,
		item,
		origin: "EVENT",
		outcome,
		resultId: `${item.id}-${title}`,
		severity: outcome === "NOT_MET" ? "MINOR" : null,
		title,
	};
}

interface Group {
	slug: string;
	name: string;
	icon: string;
	color: string;
	standing: PracticeGroupStanding["standing"];
	practices: {
		slug: string;
		name: string;
		standing: PracticeStanding["standing"];
		results: Wire<PracticeStandingResult>[];
	}[];
}

const groups: Group[] = [
	{
		slug: "review-ready-work",
		name: "Packaging work for review",
		icon: "Package",
		color: "sky",
		standing: "MIXED",
		practices: [
			{
				slug: "describe-what-and-why",
				standing: "STRENGTH",
				name: "Describe what changed and why",
				results: [
					result(retries, "MET", "The description names the failure that the retries fix."),
					result(paging, "MET", "The description explains why the query needs pages."),
				],
			},
			{
				slug: "states-how-to-verify-the-change",
				standing: "DEVELOPING",
				name: "State how to verify the change",
				results: [
					result(paging, "NOT_MET", "The description does not say how to check the paging."),
					result(
						metrics,
						"NOT_MET",
						"The description does not say how to see the new metric.",
						"Add the query that shows the queue depth, so a reviewer can check the metric.",
					),
				],
			},
		],
	},
	{
		slug: "acting-on-review-feedback",
		name: "Acting on review feedback",
		icon: "MessageSquareReply",
		color: "cyan",
		standing: "STRENGTH",
		practices: [
			{
				slug: "engaging-with-inline-review-comments",
				standing: "STRENGTH",
				name: "Respond to each review comment",
				results: [
					result(retries, "MET", "Each review comment has a reply or a follow-up commit."),
					result(paging, "MET", "The open question about page size has an answer."),
				],
			},
		],
	},
	{
		slug: "testing-discipline",
		name: "Testing your changes",
		icon: "TestTube",
		color: "amber",
		standing: "DEVELOPING",
		practices: [
			{
				slug: "ships-tests-with-the-change",
				standing: "MIXED",
				name: "Include tests with the change",
				results: [
					result(
						retries,
						"NOT_MET",
						"The retry delay has no test.",
						"Add a test that checks the delay doubles after each failed attempt.",
					),
					result(paging, "MET", "A test covers the last, partial page."),
					result(cache, "NOT_MET", "The cache expiry has no test."),
				],
			},
		],
	},
];

const practiceStandings: Wire<PracticeStanding>[] = groups.flatMap((group) =>
	group.practices.map((practice) => ({
		basis: "CURRENT_REVIEWS",
		direction: null,
		doesNotApplyOnly: false,
		groupName: group.name,
		groupSlug: group.slug,
		name: practice.name,
		slug: practice.slug,
		standing: practice.standing,
		strengths: practice.results.filter((observed) => observed.outcome === "MET"),
		toWorkOn: practice.results.filter((observed) => observed.outcome === "NOT_MET"),
		trendSupport: null,
		whatGoodLooksLike: null,
		whyItMatters: null,
	})),
);

const groupStandings: Wire<PracticeGroupStanding>[] = groups.map((group) => ({
	basis: "CURRENT_REVIEWS",
	direction: null,
	feedbackSince: daysAgo(21),
	feedbackSpanDays: 21,
	groupColor: group.color,
	groupDescription: null,
	groupIcon: group.icon,
	groupName: group.name,
	groupSlug: group.slug,
	guidance: null,
	guidanceSource: null,
	results: group.practices.flatMap((practice) => practice.results),
	sources: [{ count: 4, itemKind: "scm.pull_request" }],
	standing: group.standing,
	trendSupport: null,
}));

const reviewedPractices: Wire<ReviewedPractice>[] = groups.flatMap((group) =>
	group.practices.map((practice) => ({
		group: { color: group.color, icon: group.icon, name: group.name, slug: group.slug },
		name: practice.name,
		slug: practice.slug,
		whatGoodLooksLike: null,
		whyItMatters: null,
	})),
);

const overview: Wire<PracticeProfileOverview> = {
	activeReview: null,
	finishedWithoutObservations: null,
	reviewReadiness: {
		blocker: null,
		events: ["scm.pull_request.opened", "scm.pull_request.ready"],
	},
	changes: [
		{
			at: daysAgo(1),
			evidence: [metrics],
			feedbackId: story.feedback.verify.id,
			groupName: "Packaging work for review",
			groupSlug: "review-ready-work",
			practiceName: "State how to verify the change",
			practiceSlug: "states-how-to-verify-the-change",
			type: "FEEDBACK_NEW",
		},
	],
	latestReview: {
		feedbackAfterReview: null,
		at: daysAgo(1),
		item: metrics,
		reviewId: "review-223",
		status: "COMPLETE",
		progress: null,
	},
	reviewedItems: [retries, paging, metrics, cache],
	window: { since: daysAgo(28), until: NOW.toISOString() },
};

interface Evidence {
	item: Wire<ItemRef>;
	summary: string;
	daysAgo: number;
}

/** Open feedback on a pattern: the server raises one only after it recurs, so it cites two pieces of work. */
function feedback(
	id: string,
	practice: { slug: string; name: string; group: Group },
	text: { headline: string; body: string; nextStep: string },
	evidence: [Evidence, Evidence],
): Wire<PracticePageFeedback> {
	return {
		body: text.body,
		// The product resolves a card after three clean pieces of work in a row.
		cleanNeeded: 3,
		cleanWork: [],
		closedAt: null,
		closedBy: null,
		evidence: evidence.map((piece, index) => ({
			item: piece.item,
			recordedAt: daysAgo(piece.daysAgo),
			resultId: `${id}-result-${index}`,
			reviewId: `${id}-review-${index}`,
			summary: piece.summary,
		})),
		groupName: practice.group.name,
		groupSlug: practice.group.slug,
		headline: text.headline,
		id,
		kind: "FEEDBACK",
		nextStep: text.nextStep,
		practiceName: practice.name,
		practiceSlug: practice.slug,
		// Raised once the pattern recurs: after the review of the second piece of work, never with it.
		preparedAt: new Date(Date.parse(daysAgo(evidence[1].daysAgo)) + 12 * 60_000).toISOString(),
		readAt: null,
		response: null,
		unverifiedHistory: false,
		copy: { state: "POSTED", deadline: null, removable: true },
		whatGoodLooksLike: null,
		whyItMatters: null,
		withdrawn: false,
	};
}

const [packaging, , testing] = groups;
const practiceFeedback: Wire<PracticePageFeedback>[] =
	packaging === undefined || testing === undefined
		? []
		: [
				feedback(
					story.feedback.verify.id,
					{ ...story.feedback.verify.practice, group: packaging },
					{
						headline: story.feedback.verify.headline,
						body: "Your last two pull requests say what changed, but neither says how a reviewer can see that it works.",
						nextStep:
							"Add a short “How to verify” section with the command or the screen that shows the result.",
					},
					[
						{
							item: paging,
							summary: "The description does not say how to check the paging.",
							daysAgo: 4,
						},
						{
							item: metrics,
							summary: "The description does not say how to see the new metric.",
							daysAgo: 1,
						},
					],
				),
				feedback(
					story.feedback.tests.id,
					{ ...story.feedback.tests.practice, group: testing },
					{
						headline: story.feedback.tests.headline,
						body: "The retry delay in #214 and the cache expiry in #226 change how the service behaves, and no test pins either down.",
						nextStep:
							"Add a test for each new timing rule, such as a check that the retry delay doubles.",
					},
					[
						{ item: retries, summary: "The retry delay has no test.", daysAgo: 9 },
						{ item: cache, summary: "The cache expiry has no test.", daysAgo: 6 },
					],
				),
			];

const entries: CursorPageDtoConversationEntry = {
	content: [
		entry({
			id: "entry-1",
			seq: 1,
			kind: "USER",
			text: "Why did I get feedback about how to verify #223?",
			createdAt: minutesAgo(4),
		}),
		entry({
			id: "entry-2",
			seq: 2,
			kind: "ANSWER",
			turnStatus: "DONE",
			text: [
				"The description of #223 says what the new queue-depth metric is, but not how to see it.",
				"Your earlier pull request #219 had the same gap, so the review raised it as a pattern.",
				"",
				"Next time, add a short **How to verify** section, for example:",
				"",
				"- Run the ingest load test.",
				"- Open the *Queue* dashboard and check that `queue_depth` rises and falls.",
			].join("\n"),
			createdAt: minutesAgo(3),
		}),
	],
};

const conversation: Conversation = {
	activeTurns: [],
	id: entries.content[0]?.conversationId,
	lastAnswerAt: minutesAgo(3),
	lastReadAt: minutesAgo(3),
	latestSeq: 2,
	scopeEpoch: 0,
	threads: [],
};

const membership = (role: WorkspaceMembership["role"]) =>
	ownMembership(role, {
		account: {
			id: String(alex.id),
			status: "ACTIVE",
			displayName: alex.name,
			identities: [{ provider: "GITHUB", login: alex.login, displayName: alex.name }],
		},
		joinedAt: daysAgo(120),
	});

export const onboarding: WorkspaceOnboarding = {
	...workspaceOnboarding("Orbit Labs"),
	aiChoice: "IN_HOUSE_ONLY",
	aiOptions: [
		{
			choice: "IN_HOUSE_ONLY",
			practiceReviewsReady: true,
			conversationReady: true,
			models: [{ name: "Orbit Local", dataHandlingTier: "IN_HOUSE" }],
		},
		{
			choice: "CLOUD",
			practiceReviewsReady: true,
			conversationReady: true,
			models: [{ name: "Orbit Cloud", dataHandlingTier: "CLOUD" }],
		},
	],
	enabled: true,
	// A returning reader, who hid Get started, so no button or line covers or moves a page.
	getStartedHidden: true,
};

const consent: ConsentStatus = {
	completed: true,
	noticeVersion: "2026-10-04",
	participateInResearch: false,
};

const workspaceDetail: Wire<Workspace> = {
	accountLogin: "orbit-labs",
	createdAt: daysAgo(120),
	displayName: story.workspaces.orbit.name,
	id: 1,
	practiceReviewEventEnabled: true,
	practiceReviewRequestEnabled: true,
	boardReviewsEnabled: false,
	practicesEnabled: true,
	providerType: "GITHUB",
	publicActivityEnabled: false,
	status: "ACTIVE",
	updatedAt: daysAgo(2),
	workspaceAddress: `https://hephaestus.example/w/${WORKSPACE}`,
	workspaceSlug: WORKSPACE,
};

export const thesisWorkOptions: WorkOptions = {
	kinds: [
		{
			kind: "docs.document",
			provider: "OUTLINE",
			name: { one: "document", many: "documents" },
			part: { one: "section", many: "sections" },
			roles: ["AUTHOR"],
			onWork: [],
			events: [
				{ key: "docs.document.published", label: "Published", versionScheme: "CONTENT_DIGEST" },
				{ key: "docs.document.updated", label: "Content changed", versionScheme: "CONTENT_DIGEST" },
				{ key: "docs.document.archived", label: "Archived", versionScheme: "TERMINAL_STATE" },
			],
		},
	],
};

export const orbitWorkOptions: WorkOptions = {
	kinds: [
		{
			kind: "scm.pull_request",
			provider: "GITHUB",
			name: { one: "pull request", many: "pull requests" },
			part: { one: "file", many: "files" },
			roles: ["AUTHOR", "ASSIGNEE", "MERGER"],
			onWork: ["SUMMARY", "LINE_NOTE"],
			events: mockPracticeDefinitionOptions.itemTypes
				.filter((item) => item.kind === "scm.pull_request")
				.flatMap((item) =>
					item.events.map((event) => ({
						key: event.name,
						label: event.label,
						versionScheme: "HEAD_COMMIT" as const,
					})),
				),
		},
		{
			kind: "chat.thread",
			provider: "SLACK",
			name: { one: "thread", many: "threads" },
			part: { one: "message", many: "messages" },
			roles: ["AUTHOR"],
			onWork: [],
			events: [
				{
					key: "chat.thread.settled",
					label: "Discussion settled",
					versionScheme: "CONTENT_DIGEST",
				},
			],
		},
		...thesisWorkOptions.kinds,
	],
};

const integrations: IntegrationCatalogEntry[] = [
	{
		nextAction: "SYNC",
		managedAtProvider: true,
		credentialsStored: false,
		connectionId: 1,
		connectionState: "ACTIVE",
		displayName: "GitHub",
		scope: { one: "repository", many: "repositories" },
		kind: "GITHUB",
	},
	{
		nextAction: "NONE",
		noActionReason: "PROBLEM",
		managedAtProvider: false,
		credentialsStored: true,
		connectionState: "ACTIVE",
		connectionId: 2,
		problem: { type: "CREDENTIAL_REFUSED", action: "RECONNECT" },
		displayName: "Slack",
		scope: { one: "channel", many: "channels" },
		kind: "SLACK",
	},
	{
		nextAction: "CONNECT",
		managedAtProvider: false,
		credentialsStored: false,
		displayName: "Outline",
		connectionId: 3,
		connectionState: "ACTIVE",
		scope: { one: "collection", many: "collections" },
		kind: "OUTLINE",
	},
];

const boardIntegration: IntegrationCatalogEntry = {
	kind: "FIGMA",
	displayName: "Figma",
	connectionId: 4,
	connectionState: "ACTIVE",
	nextAction: "NONE",
	credentialsStored: false,
	managedAtProvider: true,
};

const githubSync: Wire<ConnectionSyncStatus> = {
	connectionId: 1,
	connectionState: "ACTIVE",
	kind: "GITHUB",
	health: "HEALTHY",
	resourceCounts: { total: 12, errored: 0, pending: 0, stale: 0 },
	backfillSupported: true,
	freshness: "FRESH",
	lastSuccessfulSyncAt: new Date(NOW.getTime() - 4 * 60_000).toISOString(),
	lastEventProcessedAt: new Date(NOW.getTime() - 60_000).toISOString(),
};

const agents: ModelAssignment[] = [
	{
		dataHandlingTier: "IN_HOUSE",
		enabled: true,
		purpose: "PRACTICE_REVIEW",
		ready: true,
		servedTiers: ["IN_HOUSE"],
		instanceModelId: 1,
	},
	{
		dataHandlingTier: "IN_HOUSE",
		enabled: true,
		purpose: "CONVERSATION",
		ready: true,
		servedTiers: ["IN_HOUSE"],
		instanceModelId: 1,
	},
];

const availableModel = {
	connectionDisplayName: "Orbit shared models",
	dataHandlingTier: "IN_HOUSE",
	displayName: orbitCourse.models.review,
	id: 1,
	pricingMode: "PRICED",
	per1mInputUsd: 1,
	per1mOutputUsd: 3,
	scope: "SHARED",
} satisfies AvailableLlmModel;

/** The workspace default is Automatic with Post on the work on; one group turns feedback off. */
const feedbackModes = buildFeedbackModeFixture({
	workspaceDefault: "AUTOMATIC",
	groups: Object.values(orbitCourse.groups).map((group) => ({
		slug: group.slug,
		name: group.name,
		...(group.slug === "acting-on-review-feedback" ? { override: "OFF" as const } : {}),
		practices: orbitCourse.practices
			.filter((practice) => practice.group.slug === group.slug)
			.map((practice) => ({ name: practice.name, kind: practice.itemKind })),
	})),
});

const studioKind = {
	kind: ITEM_KIND.board,
	label: itemKindLabel(ITEM_KIND.board, 1),
	events: [],
	aboutRoles: [],
	readSources: [],
	reviewOnStateDimensions: [],
	scanSupported: false,
	feedbackOnWork: false,
	scanItemKinds: [],
	applicabilityClauses: [],
	applicabilitySources: [],
} satisfies PracticeItemTypeOption;

const definitionOptions = {
	...mockPracticeDefinitionOptions,
	itemTypes: [...mockPracticeDefinitionOptions.itemTypes, studioKind],
};

const catalogExamples = {
	"describe-what-and-why": [
		"The description names the change and gives its reason.",
		"The ingest client retries transient timeouts so a short outage does not drop events.",
	],
	"states-how-to-verify-the-change": [
		"The description gives steps and the result a reviewer should see.",
		"Run the pagination test, then request the next dashboard page and check that it starts after the last row.",
	],
	"keep-the-change-reviewable": [
		"The changed files serve one clear purpose.",
		"Put the retry change and its tests together. Leave the unrelated deployment settings for another change.",
	],
	"ships-tests-with-the-change": [
		"An automated test checks the new behavior.",
		"Add a test that asserts the new queue-depth metric reports the number of waiting jobs.",
	],
	"exercise-the-failure-path": [
		"A test forces the relevant failure and checks what the code does next.",
		"Make the upstream request time out and check that the client waits before the next attempt.",
	],
	"name-the-test-behaviour": [
		"The test name describes a result in the situation it sets up.",
		"Name the test “expires the lookup after the tenant leaves” so a failure identifies the behavior.",
	],
	"engaging-with-inline-review-comments": [
		"Each actionable comment has a reply or a change that addresses it.",
		"Reply to the request for a timeout test with the commit that adds it.",
	],
	"show-what-changed-after-review": [
		"The follow-up names the edits made after review.",
		"Summarize the change to the backoff delay and name the test that now covers it.",
	],
	"issue-states-an-actionable-problem": [
		"The issue names the affected feature and gives steps to see the failure.",
		"Open the dashboard after a search returns more than one page. The next page repeats the last result.",
	],
	"issue-has-checkable-outcome": [
		"The issue states an outcome that a maintainer can verify.",
		"The next page starts with the first unseen result, even if a new result arrives between requests.",
	],
	"asks-answerable-questions": [
		"The question gives what the author tried and asks for a specific next fact.",
		"The local test passes when the fixture has one page. Which fixture reproduces the duplicate result?",
	],
	"records-significant-decisions-with-rationale": [
		"The document records the choice and the trade-off that led to it.",
		"We chose to page by cursor because insertions can shift offsets and repeat results.",
	],
	"name-what-each-area-shows": [
		"Each group of board elements has a heading that names its purpose.",
		"Label the groups “First visit”, “Borrow a book”, and “Return a book” so someone can follow the journey on their own.",
	],
	"connect-each-step-to-the-next": [
		"Connectors meet their steps, and the order follows without guessing.",
		"Connect “Scan the ticket” to “Continue to the gate” so the next step is explicit.",
	],
} as const satisfies Record<
	(typeof orbitCourse.practices)[number]["slug"],
	readonly [string, string]
>;

const catalog = {
	groups: Object.values(orbitCourse.groups).map(({ slug, name }, position) =>
		catalogGroup({ slug, name, position, description: null, icon: null, color: null }),
	),
	practices: orbitCourse.practices.map((practice, position) => {
		const { slug, itemKind, name, group, problem } = practice;
		const options = definitionOptions.itemTypes.find(({ kind }) => kind === itemKind);
		const usesPullRequest = itemKind === ITEM_KIND.pullRequest;
		const [criteria, example] = catalogExamples[slug];
		const definition = catalogPracticeDefinition({
			name,
			criteria,
			guidance: {
				whyItMatters: problem,
				whatGoodLooksLike: example,
				goingWell: null,
				guide: null,
				visual: null,
			},
			...(!usesPullRequest && {
				about: options?.aboutRoles[0] ?? null,
				reviewedBy: { by: "HEPHAESTUS", humanReason: null, limits: [] },
				reviewOn: {
					events:
						options?.events.filter((event) => event.recommended).map((event) => event.name) ?? [],
					state: {},
				},
				reads: {
					contract: MOCK_SOURCE_CONTRACT,
					sources: (options?.readSources ?? [])
						.slice(0, 1)
						.map(({ source }) => ({ source, need: "REQUIRED" as const })),
				},
				lineNotes: false,
			}),
		});
		const waiting = slug === story.waitingUpdate.slug;
		return catalogPractice({
			slug,
			kind: itemKind,
			groupSlug: group.slug,
			position,
			definition,
			shipped: waiting
				? { ...definition, criteria: "Describe what changed and explain why it is needed." }
				: definition,
			state: waiting ? "UPDATE_WAITING" : "FROM_HEPHAESTUS",
			changeKind: waiting ? "REVIEW" : "NONE",
		});
	}),
};

const setupPractices = feedbackModes.practices.map((practice) => {
	const catalogEntry = catalog.practices.find(
		(item) => item.definition.name === practice.currentVersion.name,
	);
	if (!catalogEntry) {
		throw new Error(`Missing catalog entry for ${practice.slug}`);
	}
	return {
		...practice,
		state:
			orbitCourse.practices.find(({ name }) => name === practice.currentVersion.name)?.active ===
			false
				? ("STOPPED" as const)
				: practice.state,
		catalogOrigin: catalogOrigin(
			catalogEntry.slug,
			catalogEntry.slug === story.waitingUpdate.slug ? "UPDATE_WAITING" : "FROM_HEPHAESTUS",
		),
	};
});
const description = setupPractices.find(
	(practice) => practice.catalogOrigin.state === "UPDATE_WAITING",
);
if (!description || description.currentVersion.name === null) {
	throw new Error("Missing practice with a catalog update");
}
const base = catalogPracticeDefinition({
	name: description.currentVersion.name,
	criteria: "Explain why the change is needed.",
});
const update = releaseProposal({
	practiceSlug: description.slug,
	currentVersionId: description.currentVersion.id,
	base,
	current: { ...base, criteria: "Explain why the change is needed and link the issue." },
	offered: { ...base, criteria: "Describe the change and explain why it is needed." },
	fields: [
		{
			field: "CRITERIA",
			changedLocally: true,
			offeredChanged: true,
			conflict: true,
			suggestion: "CURRENT",
		},
	],
});

const draft: PracticeProposal = {
	etag: '"draft"',
	slug: "scope-one-reviewable-change",
	kind: "scm.pull_request",
	state: "DRAFT",
	definition: catalogPracticeDefinition({
		name: "Keep the change reviewable",
		criteria: "Keep the pull request focused on one change.",
	}),
	versionId: "505",
	expectedVersionId: "505",
	versionNumber: 1,
	trialState: "NOT_TRIED",
};

const noReviewFeedback: Wire<OffsetPageDtoReviewFeedback> = {
	content: [],
	page: 0,
	size: 20,
	totalElements: 0,
	totalPages: 0,
};

const ws = `*/workspaces/${WORKSPACE}`;
function practiceDetailReads(
	workspace: string,
	practices: typeof setupPractices,
	canAdminister: boolean,
) {
	const read = (slug: string | readonly string[] | undefined, history: boolean) => {
		if (!canAdminister) {
			return new HttpResponse(null, { status: 403 });
		}
		const practice = practices.find((candidate) => candidate.slug === slug);
		if (!practice) {
			return new HttpResponse(null, { status: 404 });
		}
		return HttpResponse.json(history ? [practice.currentVersion] : practice);
	};
	return [
		http.get(`${workspace}/practices/:practiceSlug/versions`, ({ params }) =>
			read(params.practiceSlug, true),
		),
		http.get(`${workspace}/practices/:practiceSlug`, ({ params }) =>
			read(params.practiceSlug, false),
		),
	];
}

function conversationReads(
	path: string,
	shown: Conversation,
	messages: CursorPageDtoConversationEntry,
) {
	return [
		// Every conversation read names the scope it answered in.
		http.get(`${path}/conversation`, () =>
			HttpResponse.json(shown, {
				headers: { "X-Conversation-Scope-Epoch": String(shown.scopeEpoch) },
			}),
		),
		http.get(`${path}/conversation/entries`, () =>
			HttpResponse.json(messages, {
				headers: { "X-Conversation-Scope-Epoch": String(shown.scopeEpoch) },
			}),
		),
		// Keep the capture on one moment without reconnecting.
		http.get(
			`${path}/conversation/events`,
			() =>
				new HttpResponse("retry: 3600000\n\n", {
					headers: { "Content-Type": "text/event-stream" },
				}),
		),
	];
}

const emptyConversation: Conversation = {
	activeTurns: [],
	latestSeq: 0,
	scopeEpoch: 0,
	threads: [],
};

function courseWorkspaceHandlers(role: WorkspaceMembership["role"], canAdminister: boolean) {
	return focusedCourses.flatMap((course, index) => {
		const coursePath = `*/workspaces/${course.slug}`;
		const provider = course.slug === "seminar" ? "OUTLINE" : "FIGMA";
		const reviewed = new Set(
			course.practices.map(({ workspacePracticeSlug }) => workspacePracticeSlug),
		);
		const practices = setupPractices.filter(({ slug }) => reviewed.has(slug));
		const groupSlugs = new Set<string>(course.groups.map(({ slug }) => slug));
		const stores = new Set(course.work.map(({ item }) => item.container));
		const workspaceId = course.slug === "seminar" ? 2 : 40 + index;
		const connectionId = provider === "OUTLINE" ? 21 : 40;
		return [
			http.get(coursePath, () =>
				HttpResponse.json({
					...workspaceDetail,
					id: workspaceId,
					workspaceSlug: course.slug,
					displayName: course.name,
					accountLogin: course.slug === "seminar" ? "thesis-seminar" : course.slug,
					providerType: undefined,
				}),
			),
			http.get(`${coursePath}/members/me`, () => HttpResponse.json(membership(role))),
			http.get(`${coursePath}/setup`, () =>
				HttpResponse.json(
					canAdminister
						? {
								open: false,
								sources: [
									{
										provider,
										active: true,
										failed: false,
										selected: true,
										usable: true,
										ready: true,
									},
								],
							}
						: {},
				),
			),
			http.get(`${coursePath}/work-options`, () =>
				HttpResponse.json(
					provider === "OUTLINE"
						? thesisWorkOptions
						: ({
								kinds: [
									{
										kind: course.work[0].item.kind,
										provider,
										name: { one: "board", many: "boards" },
										part: { one: "section", many: "sections" },
										roles: [],
										onWork: [],
										events: [],
									},
								],
							} satisfies WorkOptions),
				),
			),
			http.get(`${coursePath}/onboarding/me`, () =>
				HttpResponse.json({ ...onboarding, workspaceName: course.name }),
			),
			http.get(`${coursePath}/connections/catalog`, () =>
				HttpResponse.json(
					[...integrations, boardIntegration]
						.filter(({ kind }) => kind === provider)
						.map((integration) => ({
							...integration,
							connectionId,
							connectionState: "ACTIVE",
							nextAction: "SYNC",
						})),
				),
			),
			http.get(`${coursePath}/connections/${connectionId}/sync`, () =>
				HttpResponse.json({
					...githubSync,
					connectionId,
					kind: provider,
					...(provider === "FIGMA"
						? {
								backfillSupported: false,
								lastSuccessfulSyncAt: undefined,
								lastEventProcessedAt: daysAgo(2),
								resourceCounts: { total: 0, pending: 0, stale: 0, errored: 0 },
							}
						: { resourceCounts: { ...githubSync.resourceCounts, total: stores.size } }),
				}),
			),
			http.get(`${coursePath}/model-assignments`, () => HttpResponse.json(agents)),
			http.get(`${coursePath}/practices`, () => HttpResponse.json(practices)),
			http.get(`${coursePath}/practices/definition-options`, () =>
				HttpResponse.json(mockPracticeDefinitionOptions),
			),
			http.get(`${coursePath}/practice-groups`, () =>
				HttpResponse.json(feedbackModes.groups.filter(({ slug }) => groupSlugs.has(slug))),
			),
			http.get(`${coursePath}/practices/feedback-modes`, () =>
				HttpResponse.json(
					course.feedback.length > 0
						? feedbackModes.rollup
						: {
								...feedbackModes.rollup,
								automatic: 0,
								automaticWorkCopyOff: 0,
								onRequest: 0,
								off: course.practices.length,
								defaultMode: "OFF",
							},
				),
			),
			...practiceDetailReads(coursePath, practices, canAdminister),
			...conversationReads(coursePath, emptyConversation, { content: [] }),
		];
	});
}

/** The API answers that the user-guide screens need, for a reader with this workspace role. */
export const handlers = (role: WorkspaceMembership["role"], instanceAdmin = false) => {
	let { getStartedHidden } = onboarding;
	const canAdminister = instanceAdmin || role === "ADMIN" || role === "OWNER";
	return [
		...overviewHandlers(role, instanceAdmin),
		...courseWorkspaceHandlers(role, canAdminister),
		http.get("*/user", () =>
			HttpResponse.json(
				instanceAdmin
					? { ...reader, appRole: "APP_ADMIN", roles: ["ROLE_USER", "ROLE_ADMIN"] }
					: reader,
			),
		),
		http.get("*/admin/product-feedback", () =>
			HttpResponse.json({ content: [], page: 0, size: 1, totalElements: 0, totalPages: 0 }),
		),
		http.get("*/admin/settings/silent-mode", () =>
			HttpResponse.json({ engaged: false, etag: '"1"' }),
		),
		http.get("*/admin/practice-catalog", () => HttpResponse.json(catalog)),
		http.get("*/admin/practice-catalog/definition-options", () =>
			HttpResponse.json(definitionOptions),
		),
		http.get("*/admin/practice-catalog/practices/:slug", ({ params }) => {
			const practice = catalog.practices.find(({ slug }) => slug === params.slug);
			return practice ? HttpResponse.json(practice) : new HttpResponse(null, { status: 404 });
		}),
		http.get("*/admin/practice-catalog/groups/:slug", ({ params }) => {
			const group = catalog.groups.find(({ slug }) => slug === params.slug);
			return group ? HttpResponse.json(group) : new HttpResponse(null, { status: 404 });
		}),
		http.get("*/admin/practice-catalog/practices/:slug/release", ({ params }) => {
			const practice = catalog.practices.find(({ slug }) => slug === params.slug);
			if (practice?.state !== "UPDATE_WAITING" || practice.shipped === null) {
				return new HttpResponse(null, { status: 404 });
			}
			return HttpResponse.json({
				practiceSlug: practice.slug,
				etag: practice.etag,
				base: practice.definition,
				current: practice.definition,
				offered: practice.shipped,
				offeredDigest: update.offeredDigest,
				currentVersionId: null,
				currentPackage: null,
				offeredPackage: null,
				eligibleWorkspaceCount: 1,
				fields: [
					{
						field: "CRITERIA",
						changedLocally: false,
						offeredChanged: true,
						conflict: false,
						suggestion: "OFFERED",
					},
				],
			} satisfies CatalogPracticeRelease);
		}),
		http.get(`${ws}/practices/definition-options`, () =>
			HttpResponse.json(mockPracticeDefinitionOptions),
		),
		http.get(`${ws}/practice-drafts/proposals`, () => HttpResponse.json([draft])),
		http.get(`${ws}/practices/releases`, () => HttpResponse.json([update])),
		http.get("*/user/consent", () => HttpResponse.json(consent)),
		// Never restored: no banner shows.
		http.get("*/user/restore-notice", () => new HttpResponse(null, { status: 204 })),
		http.get("*/workspaces", () => HttpResponse.json(previewWorkspaces)),
		http.get(`*/workspaces/${harbourCourse.slug}`, () =>
			HttpResponse.json({
				...workspaceDetail,
				id: 39,
				workspaceSlug: harbourCourse.slug,
				displayName: harbourCourse.name,
				practicesEnabled: false,
			}),
		),
		http.get(`*/workspaces/${harbourCourse.slug}/members/me`, () =>
			HttpResponse.json(membership(role)),
		),
		http.get(`*/workspaces/${harbourCourse.slug}/onboarding/me`, () =>
			HttpResponse.json({ ...onboarding, workspaceName: harbourCourse.name }),
		),
		http.get(ws, () => HttpResponse.json(workspaceDetail)),
		http.get(`${ws}/connections/catalog`, () =>
			HttpResponse.json([...integrations, boardIntegration]),
		),
		http.get(`${ws}/connections/1/sync`, () => HttpResponse.json(githubSync)),
		http.get(`${ws}/connections/3/sync`, () =>
			HttpResponse.json({ ...githubSync, connectionId: 3, kind: "OUTLINE" }),
		),
		http.get(`${ws}/connections/4/sync`, () =>
			HttpResponse.json({
				...githubSync,
				connectionId: 4,
				kind: "FIGMA",
				backfillSupported: false,
				lastSuccessfulSyncAt: undefined,
				lastEventProcessedAt: daysAgo(2),
				resourceCounts: { total: 0, pending: 0, stale: 0, errored: 0 },
			}),
		),
		http.get(`${ws}/connections/2/sync`, () =>
			HttpResponse.json({
				...githubSync,
				connectionId: 2,
				kind: "SLACK",
				health: "DEGRADED",
				backfillSupported: false,
				lastSuccessfulSyncAt: daysAgo(2),
			}),
		),
		http.get(`${ws}/failed-events`, () => HttpResponse.json({ content: [] })),
		http.get(`${ws}/model-assignments`, () => HttpResponse.json(agents)),
		http.get(`${ws}/llm/available-models`, () => HttpResponse.json([availableModel])),
		http.get(`${ws}/llm/settings`, () => HttpResponse.json({ ownProviderAllowed: false })),
		http.get(`${ws}/practices`, () => HttpResponse.json(setupPractices)),
		http.get(`${ws}/practice-groups`, () => HttpResponse.json(feedbackModes.groups)),
		http.get(`${ws}/practice-settings`, () => HttpResponse.json(feedbackModes.practiceSettings)),
		http.get(`${ws}/feedback-settings`, () => HttpResponse.json(feedbackModes.feedbackSettings)),
		http.get(`${ws}/practices/feedback-modes`, () => HttpResponse.json(feedbackModes.rollup)),
		http.get(`${ws}/practices/reviews/feedback`, () => HttpResponse.json(noReviewFeedback)),
		http.get(`${ws}/practices/reviews/tab-counts`, () =>
			HttpResponse.json({
				reviews: 0,
				results: 0,
				problems: 0,
				feedback: noReviewFeedback.totalElements,
			}),
		),
		http.get(`${ws}/members/me`, () => HttpResponse.json(membership(role))),
		http.get(`${ws}/onboarding/me`, () => HttpResponse.json({ ...onboarding, getStartedHidden })),
		http.put(`${ws}/onboarding/me/get-started`, async ({ request }) => {
			const body: unknown = await request.json();
			if (
				body !== null &&
				typeof body === "object" &&
				"hidden" in body &&
				typeof body.hidden === "boolean"
			) {
				getStartedHidden = body.hidden;
				return HttpResponse.json({ ...onboarding, getStartedHidden });
			}
			return new HttpResponse(null, { status: 400 });
		}),
		http.get(`${ws}/passkey-policy`, () =>
			HttpResponse.json({ required: false, assuranceEnforced: true, instanceRequired: false }),
		),
		http.get(`${ws}/public-activity`, () =>
			HttpResponse.json({
				enabled: false,
				allowSearchEngines: false,
				contributorsWithoutAccount: false,
			}),
		),
		http.get(`${ws}/activity/hidden-contributors`, () => HttpResponse.json([])),
		http.get(`${ws}/support-resources`, () => HttpResponse.json({})),
		http.get(`${ws}/work-options`, () => HttpResponse.json(orbitWorkOptions)),
		http.get(`${ws}/setup`, () => HttpResponse.json(role === "ADMIN" ? { open: false } : {})),
		http.get(`${ws}/practices/reviewed`, () => HttpResponse.json(reviewedPractices)),
		http.get(`${ws}/practices/standings`, () => HttpResponse.json(practiceStandings)),
		http.get(`${ws}/practice-groups/standings`, () => HttpResponse.json(groupStandings)),
		http.get(`${ws}/practice-profile/overview`, () => HttpResponse.json(overview)),
		http.get(`${ws}/practices/feedback/practice-page`, () => HttpResponse.json(practiceFeedback)),
		...practiceDetailReads(ws, setupPractices, canAdminister),
		...conversationReads(ws, conversation, entries),
		http.get("*/workspaces/:workspaceSlug/mcp-grants", () =>
			canAdminister ? HttpResponse.json([]) : new HttpResponse(null, { status: 403 }),
		),
	];
};
