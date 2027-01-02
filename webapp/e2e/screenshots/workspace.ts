/**
 * The synthetic workspace that the user-guide screenshots show. Every person, repository and piece of
 * work here is invented; the practice and group names come from the shipped catalog, so the screens
 * show what a new workspace starts with.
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
	ManagedLearningEntry,
	MemberReviewReadiness,
	ModelAssignment,
	OffsetPageDtoReviewFeedback,
	PasskeyStatus,
	PersonalAiReadiness,
	PracticePageFeedback,
	ReviewQuestions,
	Tool,
	Workspace,
	WorkspaceMembership,
	WorkspaceOnboarding,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { currentUser } from "@/mocks/fixtures/auth";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import {
	exampleActivities,
	exampleEntry,
	exampleOutcomes,
	exampleResources,
} from "@/modules/learning/entry/learning-examples";
import { entry } from "@/modules/mentoring/sessions/fixtures";
import { reviewSettings } from "@/modules/reviews/triggers/review-settings-fixtures";

import { WORKSPACE, daysAgo, minutesAgo, story } from "#screenshot-story";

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

interface Group {
	slug: string;
	name: string;
}

const packaging: Group = { slug: "review-ready-work", name: "Packaging work for review" };
const testing: Group = { slug: "testing-discipline", name: "Testing your changes" };

const readiness: MemberReviewReadiness = {
	blocker: null,
	events: ["scm.pull_request.opened", "scm.pull_request.ready"],
};

const questions: ReviewQuestions = {
	questions: [
		{
			id: 1,
			question: "Does a test fail when the changed behavior breaks?",
			asked: true,
			basedOn: [story.feedback.tests.practice.slug],
			outcomes: ["testing-discipline"],
			relevantTo: [],
			status: "MIXED",
			work: { met: 2, partlyMet: 1, notMet: 2, inconclusive: 0, notApplicable: 1 },
		},
		{
			id: 2,
			question: "Does the description say how a reviewer can check the change?",
			asked: true,
			basedOn: [story.feedback.verify.practice.slug],
			outcomes: ["communication"],
			relevantTo: [],
			status: "NEEDS_ATTENTION",
			work: { met: 1, partlyMet: 0, notMet: 3, inconclusive: 0, notApplicable: 0 },
		},
		{
			id: 3,
			question: "Does the description say what changed and why?",
			asked: true,
			basedOn: ["describe-what-and-why"],
			outcomes: ["communication"],
			relevantTo: [],
			status: "GOING_WELL",
			work: { met: 4, partlyMet: 0, notMet: 0, inconclusive: 0, notApplicable: 0 },
		},
	],
	entries: [
		{ key: "testing-discipline", type: "COMPETENCY", name: "Testing", findings: 0 },
		{ key: "communication", type: "COMPETENCY", name: "Communication", findings: 0 },
	],
	otherFindings: 0,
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
			checkId: `${id}-result-${index}`,
			reviewId: `${id}-review-${index}`,
			summary: piece.summary,
		})),
		groupName: practice.group.name,
		groupSlug: practice.group.slug,
		headline: text.headline,
		id,
		kind: "FEEDBACK",
		name: practice.name,
		nextStep: text.nextStep,
		practiceSlug: practice.slug,
		// Raised once the pattern recurs: after the review of the second piece of work, never with it.
		preparedAt: new Date(Date.parse(daysAgo(evidence[1].daysAgo)) + 12 * 60_000).toISOString(),
		readAt: null,
		response: null,
		comment: {
			item: evidence[1].item,
			postedAt: new Date(Date.parse(daysAgo(evidence[1].daysAgo)) + 13 * 60_000).toISOString(),
			url: `https://github.com/acme/shop/issues/comments/${id}`,
			removable: true,
		},
	};
}

const practiceFeedback: Wire<PracticePageFeedback>[] = [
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
};

const aiChoice: Wire<AccountAiChoice> = { choice: "IN_HOUSE_ONLY", updatedAt: daysAgo(30) };
const personalAi: PersonalAiReadiness = { readiness: "NOT_SET_UP" };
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

const thesisTools: Tool[] = [
	{
		key: "OUTLINE",
		name: "Outline",
		connected: true,
		placeKinds: [],
		types: [
			{
				statuses: [],
				kind: "outline.document",
				name: { one: "document", many: "documents" },
				events: [
					{
						key: "published",
						label: "Published",
					},
					{
						key: "new_version",
						label: "Content changed",
					},
					{ key: "archived", label: "Archived" },
				],
			},
		],
	},
];

const orbitTools: Tool[] = [
	{
		key: "GITHUB",
		name: "GitHub",
		connected: true,
		placeKinds: [],
		types: [
			{
				statuses: [],
				kind: "github.pull_request",
				name: { one: "pull request", many: "pull requests" },
				events: [
					{ key: "opened", label: "Opened" },
					{ key: "ready_for_review", label: "Marked ready for review" },
					{ key: "new_version", label: "New commits pushed" },
				],
			},
		],
	},
	{
		key: "SLACK",
		name: "Slack",
		connected: true,
		placeKinds: [],
		types: [
			{
				statuses: [],
				kind: "slack.thread",
				name: { one: "thread", many: "threads" },
				events: [
					{
						key: "settled",
						label: "Discussion settled",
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

const noReviewFeedback: Wire<OffsetPageDtoReviewFeedback> = {
	content: [],
	page: 0,
	size: 20,
	totalElements: 0,
	totalPages: 0,
};

const competencies = exampleOutcomes.filter(({ type }) => type === "COMPETENCY");
const learningEntries: ManagedLearningEntry[] = [
	...exampleOutcomes,
	...exampleActivities,
	...exampleResources,
].map(({ key, helpedBy, helpsWith }) => {
	const { kind, type, state, name, icon, color } = exampleEntry(key);
	return {
		key,
		kind,
		type,
		state,
		name,
		icon,
		color,
		helpedBy,
		helpsWith,
		namedBy: [],
		position: type === "COMPETENCY" ? competencies.findIndex((one) => one.key === key) : null,
		origin: "CATALOG",
		releaseOffered: false,
		currentVersion: 1,
		draft: null,
	};
});

const ws = `*/workspaces/${WORKSPACE}`;

/** The API answers that the user-guide screens need, for a reader with this workspace role. */
export const handlers = (role: WorkspaceMembership["role"]) => [
	http.get("*/user", () => HttpResponse.json(reader)),
	http.get("*/user/consent", () => HttpResponse.json(consent)),
	// What the settings read.
	http.get("*/user/ai-choice", () => HttpResponse.json(aiChoice)),
	http.get("*/user/personal-ai", () => HttpResponse.json(personalAi)),
	http.get("*/user/settings", () => HttpResponse.json({ practiceFeedbackDeliveryEnabled: true })),
	http.get("*/user/passkeys", () => HttpResponse.json(passkeys)),
	http.get("*/user/identities", () => HttpResponse.json([])),
	http.get("*/identity-providers", () => HttpResponse.json([])),
	// Never restored: no banner shows.
	http.get("*/user/restore-notice", () => new HttpResponse(null, { status: 204 })),
	http.get("*/workspaces", () => HttpResponse.json([workspace])),
	http.get(ws, () => HttpResponse.json(workspaceDetail)),
	http.get(`${ws}/connections/catalog`, () => HttpResponse.json(integrations)),
	http.get(`${ws}/connections`, () => HttpResponse.json(connections)),
	http.get(`${ws}/failed-events`, () => HttpResponse.json({ content: [] })),
	http.get(`${ws}/model-assignments`, () => HttpResponse.json(agents)),
	http.get(`${ws}/mentoring-settings`, () =>
		HttpResponse.json({
			sharedConversations: true,
			privateConversations: true,
			offForOrganization: false,
		}),
	),
	http.get(`${ws}/practices/reviews/feedback`, () => HttpResponse.json(noReviewFeedback)),
	http.get(`${ws}/practices/reviews/tab-counts`, () =>
		HttpResponse.json({
			reviews: 0,
			checks: 0,
			problems: 0,
			feedback: noReviewFeedback.totalElements,
		}),
	),
	http.get(`${ws}/members/me`, () => HttpResponse.json(membership(role))),
	http.get(`${ws}/onboarding/me`, () => HttpResponse.json(onboarding)),
	http.get(`${ws}/tools`, () => HttpResponse.json(orbitTools)),
	http.get(`${ws}/setup`, () => HttpResponse.json(role === "ADMIN" ? { open: false } : {})),
	http.get(`${ws}/reviews/readiness`, () => HttpResponse.json(readiness)),
	http.get(`${ws}/admin/review-settings`, () => HttpResponse.json(reviewSettings())),
	http.get(`${ws}/practices/review-schedules`, () => HttpResponse.json([])),
	http.get(`${ws}/practices/review-batches`, () => HttpResponse.json({ content: [] })),
	http.get(`${ws}/reviews/questions`, () => HttpResponse.json(questions)),
	http.get(`${ws}/practices/feedback/practice-page`, () => HttpResponse.json(practiceFeedback)),
	http.get(`${ws}/learning/outcomes`, () => HttpResponse.json(exampleOutcomes)),
	http.get(`${ws}/learning/activities`, () => HttpResponse.json(exampleActivities)),
	http.get(`${ws}/learning/resources`, () => HttpResponse.json(exampleResources)),
	http.get<{ key: string }>(`${ws}/learning/entries/:key`, ({ params: { key } }) =>
		HttpResponse.json(exampleEntry(key)),
	),
	http.get(`${ws}/learning/entries`, () => HttpResponse.json(learningEntries)),
	http.get(`${ws}/learning/releases`, () => HttpResponse.json([])),
	http.get(`${ws}/plans/goals`, () => HttpResponse.json([])),
	// Every conversation read names the scope and the position it answered at.
	http.get(`${ws}/mentoring/conversations/:conversation`, () =>
		HttpResponse.json(conversation, { headers: AT }),
	),
	http.get(`${ws}/mentoring/conversations/:conversation/entries`, () =>
		HttpResponse.json(entries, { headers: AT }),
	),
	// An open stream with no events: each screen shows one moment. The long retry keeps the browser
	// from reconnecting, and from showing that live updates paused, while it captures.
	http.get(
		`${ws}/mentoring/conversations/:conversation/events`,
		() =>
			new HttpResponse("retry: 3600000\n\n", {
				headers: { "Content-Type": "text/event-stream" },
			}),
	),
];
