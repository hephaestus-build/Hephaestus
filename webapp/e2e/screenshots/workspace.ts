/**
 * The synthetic workspace that the user-guide screenshots show. Every person, repository and piece of
 * work here is invented; the practice and group names come from the shipped catalog, so the screens
 * show what a new workspace adopts.
 */
import { HttpResponse, http } from "msw";

import type {
	AccountAiChoice,
	ConnectionDetail,
	ConsentStatus,
	Conversation,
	CurrentUserView,
	CursorPageDtoConversationEntry,
	IntegrationCatalogEntry,
	ItemRef,
	ModelAssignment,
	OffsetPageDtoReviewFeedback,
	PasskeyStatus,
	PersonalAiReadiness,
	PracticeGroupStanding,
	PracticePageFeedback,
	PracticeProfileOverview,
	PracticeProposal,
	PracticeStanding,
	PracticeStandingResult,
	ProductFeedbackSharing,
	ReviewedPractice,
	Tool,
	Workspace,
	WorkspaceMembership,
	WorkspaceOnboarding,
} from "@/api/types.gen";
import { entry } from "@/areas/mentoring/conversation/fixtures";
import {
	catalogGroup,
	catalogPractice,
	catalogPracticeDefinition,
} from "@/areas/practices/admin/catalog/fixtures";
import { releaseProposal } from "@/areas/practices/admin/practices/fixtures";
import { buildFeedbackModeFixture } from "@/areas/practices/admin/practices/practice-feedback-mode/fixtures";
import type { Wire } from "@/lib/dates";
import { currentUser } from "@/mocks/fixtures/auth";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { catalogOrigin, mockPracticeDefinitionOptions } from "@/mocks/fixtures/practice";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";

import { NOW, WORKSPACE, daysAgo, minutesAgo, story } from "#screenshot-story";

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

const AT = { "X-Conversation-Scope-Epoch": "0", "X-Conversation-Position": "2" };

const conversation: Conversation = {
	activeTurns: [],
	id: entries.content[0]?.conversationId,
	lastAnswerAt: minutesAgo(3),
	lastReadAt: minutesAgo(3),
	latestSeq: 2,
	position: 2,
	scopeEpoch: 0,
	threads: [],
};

const workspace = workspaceListItem(WORKSPACE, {
	accountLogin: "orbit-labs",
	createdAt: new Date(daysAgo(120)),
	displayName: story.workspaces.orbit.name,
	practicesEnabled: true,
	workspaceAddress: `https://hephaestus.example/w/${WORKSPACE}`,
});

const membership = (role: WorkspaceMembership["role"]) =>
	ownMembership(role, {
		account: {
			id: String(alex.id),
			status: "ACTIVE",
			displayName: alex.name,
			identities: [
				{
					reference: {
						availability: "AVAILABLE",
						kind: "account",
						id: "alex",
						origin: { provider: "GITHUB", name: "GitHub", sourceKey: "GITHUB/cloud" },
						noun: { one: "account", many: "accounts" },
						title: alex.name,
						nativeLabel: alex.login,
					},
				},
			],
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

const aiChoice: Wire<AccountAiChoice> = { choice: "IN_HOUSE_ONLY", updatedAt: daysAgo(30) };
const personalAi: PersonalAiReadiness = { readiness: "NOT_SET_UP" };
const sharing: ProductFeedbackSharing = { filesToGitHub: false, mention: false };
const passkeys: PasskeyStatus = {
	assuranceEnforced: false,
	protectionEnabled: false,
	recoveryRequired: false,
	instanceAdminRequired: false,
	workspaceAdminRequired: false,
	verified: false,
	credentials: [],
};

const consent: ConsentStatus = {
	completed: true,
	noticeVersion: "2026-10-04",
	participateInResearch: false,
};
const workspaceDetail: Wire<Workspace> = {
	hasScmIdentity: true,
	ownActivitySources: ["GITHUB/cloud", "GITLAB/orbit"],
	hasRoster: true,
	accountLogin: "orbit-labs",
	createdAt: daysAgo(120),
	displayName: story.workspaces.orbit.name,
	id: 1,
	practiceReviewEventEnabled: true,
	practiceReviewRequestEnabled: true,
	boardReviewsEnabled: false,
	practicesEnabled: true,
	status: "ACTIVE",
	updatedAt: daysAgo(2),
	workspaceAddress: `https://hephaestus.example/w/${WORKSPACE}`,
	workspaceSlug: WORKSPACE,
};

const activityOnly = { statuses: [], onWork: [], peopleRoles: [], roles: ["AUTHOR" as const] };

const thesisTools: Tool[] = [
	{
		key: "OUTLINE",
		name: "Outline",
		connected: true,
		placeKinds: [],
		activities: [],
		types: [
			{
				...activityOnly,
				key: "outline.document",
				kind: "docs.document",
				name: { one: "document", many: "documents" },
				part: { one: "section", many: "sections" },
				group: "Work",
				events: [
					{
						key: "docs.document.published",
						label: "Published",
						versionScheme: "CONTENT_DIGEST",
					},
					{
						key: "docs.document.updated",
						label: "Content changed",
						versionScheme: "CONTENT_DIGEST",
					},
					{ key: "docs.document.archived", label: "Archived", versionScheme: "TERMINAL_STATE" },
				],
			},
		],
	},
];

const practiceOptions = {
	...mockPracticeDefinitionOptions,
	itemTypes: [
		...mockPracticeDefinitionOptions.itemTypes,
		{
			kind: "scm.pull_request_review",
			label: "Pull request review",
			aboutRoles: ["AUTHOR"],
			events: [],
			readSources: [],
			reviewOnStateDimensions: [],
			feedbackOnWork: false,
			applicabilityClauses: [],
			applicabilitySources: [],
		},
	],
};

const orbitTools: Tool[] = [
	{
		key: "GITHUB",
		name: "GitHub",
		connected: true,
		placeKinds: [],
		activities: [],
		types: [
			{
				...activityOnly,
				key: "github.pull_request_review",
				kind: "scm.pull_request_review",
				name: { one: "pull request review", many: "pull request reviews" },
				part: { one: "file", many: "files" },
				peopleRoles: ["AUTHOR"],
				group: "Code",
				events: [],
			},
			{
				...activityOnly,
				key: "github.pull_request",
				kind: "scm.pull_request",
				name: { one: "pull request", many: "pull requests" },
				part: { one: "file", many: "files" },
				roles: ["AUTHOR", "ASSIGNEE", "MERGER"],
				group: "Code",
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
		],
	},
	{
		key: "SLACK",
		name: "Slack",
		connected: true,
		placeKinds: [],
		activities: [],
		types: [
			{
				...activityOnly,
				key: "slack.thread",
				kind: "chat.thread",
				name: { one: "thread", many: "threads" },
				part: { one: "message", many: "messages" },
				group: "Work",
				events: [
					{
						key: "chat.thread.settled",
						label: "Discussion settled",
						versionScheme: "CONTENT_DIGEST",
					},
				],
			},
		],
	},
	...thesisTools,
];

const integrations: IntegrationCatalogEntry[] = [
	{
		nextAction: "SYNC",
		managedAtProvider: true,
		severalConnections: true,
		credentialsStored: false,
		connectionId: 1,
		connectionState: "ACTIVE",
		displayName: "GitHub",
		scope: { one: "repository", many: "repositories" },
		reference: {
			availability: "AVAILABLE",
			kind: "tool",
			id: "GITHUB/cloud",
			title: "GitHub",
			origin: { provider: "GITHUB", name: "GitHub", sourceKey: "GITHUB/cloud" },
			noun: { one: "tool", many: "tools" },
		},
		kind: "GITHUB",
	},
	{
		nextAction: "CONNECT",
		managedAtProvider: false,
		severalConnections: false,
		credentialsStored: false,
		displayName: "Slack",
		scope: { one: "channel", many: "channels" },
		reference: {
			availability: "AVAILABLE",
			kind: "tool",
			id: "SLACK/cloud",
			title: "Slack",
			origin: { provider: "SLACK", name: "Slack", sourceKey: "SLACK/cloud" },
			noun: { one: "tool", many: "tools" },
		},
		kind: "SLACK",
	},
	{
		nextAction: "CONNECT",
		managedAtProvider: false,
		severalConnections: false,
		credentialsStored: false,
		displayName: "Outline",
		scope: { one: "collection", many: "collections" },
		reference: {
			availability: "AVAILABLE",
			kind: "tool",
			id: "OUTLINE/cloud",
			title: "Outline",
			origin: { provider: "OUTLINE", name: "Outline", sourceKey: "OUTLINE/cloud" },
			noun: { one: "tool", many: "tools" },
		},
		kind: "OUTLINE",
	},
];

const connections: Wire<ConnectionDetail>[] = [
	{
		id: 1,
		kind: "GITHUB",
		family: "SCM",
		displayName: "GitHub",
		reference: {
			availability: "AVAILABLE",
			kind: "tool",
			id: "1",
			title: "orbit-labs",
			origin: { provider: "GITHUB", name: "GitHub", sourceKey: "GITHUB/cloud" },
			noun: { one: "tool", many: "tools" },
		},
		state: "ACTIVE",
		nextAction: "SYNC",
		managedAtProvider: true,
		credentialsStored: false,
		membersJoin: true,
		progress: {
			included: { total: 12, errored: 0, pending: 0, stale: 0 },
			lastSuccessfulSyncAt: minutesAgo(4).toISOString(),
		},
		createdAt: daysAgo(90),
		updatedAt: minutesAgo(4).toISOString(),
		etag: "1",
	},
];

const agents: ModelAssignment[] = [
	{
		dataHandlingTier: "IN_HOUSE",
		enabled: true,
		purpose: "PRACTICE_REVIEW",
		ready: true,
		servedTiers: ["IN_HOUSE"],
		workspaceModelId: 1,
	},
	{
		dataHandlingTier: "IN_HOUSE",
		enabled: true,
		purpose: "CONVERSATION",
		ready: true,
		servedTiers: ["IN_HOUSE"],
		workspaceModelId: 1,
	},
];

/** The workspace default is Automatic with Post on the work on; one group turns feedback off. */
const feedbackModes = buildFeedbackModeFixture({
	workspaceDefault: "AUTOMATIC",
	groups: groups.map((group) => ({
		slug: group.slug,
		name: group.name,
		...(group.slug === "acting-on-review-feedback" ? { override: "OFF" as const } : {}),
		practices: group.practices.map((practice) => ({ name: practice.name })),
	})),
});

const catalog = {
	groups: groups.map(({ slug, name }, position) =>
		catalogGroup({ slug, name, position, description: null, icon: null, color: null }),
	),
	practices: groups.flatMap((group) =>
		group.practices.map(({ slug, name }, position) =>
			catalogPractice({
				slug,
				groupSlug: group.slug,
				position,
				definition: catalogPracticeDefinition({ name }),
			}),
		),
	),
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

/** The API answers that the user-guide screens need, for a reader with this workspace role. */
export const handlers = (role: WorkspaceMembership["role"], instanceAdmin = false) => [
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
	http.get("*/admin/settings/emergency-stop", () =>
		HttpResponse.json({ engaged: false, etag: '"none"' }),
	),
	http.get("*/admin/practice-catalog", () => HttpResponse.json(catalog)),
	http.get("*/admin/practice-catalog/definition-options", () => HttpResponse.json(practiceOptions)),
	http.get(`${ws}/practices/definition-options`, () => HttpResponse.json(practiceOptions)),
	http.get(`${ws}/practice-drafts/proposals`, () => HttpResponse.json([draft])),
	http.get(`${ws}/practices/releases`, () => HttpResponse.json([update])),
	http.get("*/user/consent", () => HttpResponse.json(consent)),
	// What the settings read.
	http.get("*/user/ai-choice", () => HttpResponse.json(aiChoice)),
	http.get("*/user/personal-ai", () => HttpResponse.json(personalAi)),
	http.get("*/user/settings", () => HttpResponse.json({ practiceFeedbackDeliveryEnabled: true })),
	http.get("*/user/passkeys", () => HttpResponse.json(passkeys)),
	http.get("*/user/identities", () => HttpResponse.json([])),
	http.get("*/user/person-data-deliveries", () => HttpResponse.json([])),
	http.get("*/identity-providers", () => HttpResponse.json([])),
	http.get("*/product-feedback/sharing", () => HttpResponse.json(sharing)),
	// Never restored: no banner shows.
	http.get("*/user/restore-notice", () => new HttpResponse(null, { status: 204 })),
	http.get("*/workspaces", () => HttpResponse.json([workspace])),
	http.get(ws, () => HttpResponse.json(workspaceDetail)),
	http.get(`${ws}/connections/catalog`, () => HttpResponse.json(integrations)),
	http.get(`${ws}/connections`, () => HttpResponse.json(connections)),
	http.get(`${ws}/failed-events`, () => HttpResponse.json({ content: [] })),
	http.get(`${ws}/model-assignments`, () => HttpResponse.json(agents)),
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
	http.get(`${ws}/onboarding/me`, () => HttpResponse.json(onboarding)),
	http.get(`${ws}/tools`, () => HttpResponse.json(orbitTools)),
	http.get(`${ws}/setup`, () => HttpResponse.json(role === "ADMIN" ? { open: false } : {})),
	http.get(`${ws}/practices/reviewed`, () => HttpResponse.json(reviewedPractices)),
	http.get(`${ws}/practices/standings`, () => HttpResponse.json(practiceStandings)),
	http.get(`${ws}/practice-groups/standings`, () => HttpResponse.json(groupStandings)),
	http.get(`${ws}/practice-profile/overview`, () => HttpResponse.json(overview)),
	http.get(`${ws}/practices/feedback/practice-page`, () => HttpResponse.json(practiceFeedback)),
	// Every conversation read names the scope and the position it answered at.
	http.get(`${ws}/conversation`, () => HttpResponse.json(conversation, { headers: AT })),
	http.get(`${ws}/conversation/entries`, () => HttpResponse.json(entries, { headers: AT })),
	// An open stream with no events: each screen shows one moment. The long retry keeps the browser
	// from reconnecting, and from showing that live updates paused, while it captures.
	http.get(
		`${ws}/conversation/events`,
		() =>
			new HttpResponse("retry: 3600000\n\n", {
				headers: { "Content-Type": "text/event-stream" },
			}),
	),
];

/** One GitLab site for the example, or two sites with the same change number for the practice page. */
export function sourceHandlers(mode: "gitlab" | "mixed") {
	const gitlab = { provider: "GITLAB", name: "GitLab", sourceKey: "GITLAB/orbit" };
	const github = { provider: "GITHUB", name: "GitHub", sourceKey: "GITHUB/cloud" };
	const sites = (mode === "mixed" ? [github, gitlab] : [gitlab]).map((origin) => ({
		availability: "AVAILABLE" as const,
		id: origin.sourceKey,
		kind: "site",
		noun: { one: "site", many: "sites" },
		title: origin.name,
		origin,
	}));
	const merge = { one: "merge request", many: "merge requests" };
	const tools = orbitTools.flatMap((tool): Tool[] => {
		if (tool.key !== "GITHUB") {
			return [tool];
		}
		const lab: Tool = {
			...tool,
			key: gitlab.provider,
			name: gitlab.name,
			types: tool.types.map((type) => ({
				...type,
				key: type.key.replace("github.", "gitlab.").replace("pull_request", "merge_request"),
				name:
					type.kind === "scm.pull_request"
						? merge
						: { one: "merge request review", many: "merge request reviews" },
			})),
		};
		return mode === "mixed" ? [tool, lab] : [lab];
	});
	const sources = [
		http.get("*/workspaces", () => HttpResponse.json([{ ...workspace, sites }])),
		http.get(ws, () =>
			HttpResponse.json({
				...workspaceDetail,
				providerType: mode === "gitlab" ? "GITLAB" : undefined,
			}),
		),
		http.get(`${ws}/tools`, () => HttpResponse.json(tools)),
	];
	if (mode === "gitlab") {
		return sources;
	}
	const change: Wire<ItemRef> = {
		id: "mr-219",
		kind: "scm.pull_request",
		reference: {
			availability: "AVAILABLE",
			id: "mr-219",
			kind: "scm.pull_request",
			path: "orbit-labs/dashboard",
			nativeLabel: "!219",
			origin: gitlab,
			noun: merge,
			title: "Show queue depth in the dashboard",
			url: "https://gitlab.example.com/orbit-labs/dashboard/-/merge_requests/219",
		},
	};
	const cards = practiceFeedback.map((card) =>
		card.id === story.feedback.verify.id
			? {
					...card,
					body: "Neither description tells a reviewer how to check the change.",
					evidence: card.evidence.map((piece) =>
						piece.item.id === metrics.id
							? {
									...piece,
									item: change,
									summary: "The description does not say how to check the queue depth.",
								}
							: piece,
					),
				}
			: card,
	);
	return [
		...sources,
		http.get(`${ws}/practices/feedback/practice-page`, () => HttpResponse.json(cards)),
	];
}
