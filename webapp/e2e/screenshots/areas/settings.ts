import { HttpResponse, http, type JsonBodyType } from "msw";
import {
	NOW,
	WORKSPACE,
	daysAgo,
	harbourCourse,
	minutesAgo,
	orbitCourse,
	seminarCourse,
	story,
} from "#screenshot-story";

import type {
	PeriodModelUsage,
	AccountAiChoice,
	AvailableLlmModel,
	ConfigAuditEntryView,
	ConnectionDetail,
	ConnectionSummary,
	ConnectionSyncStatus,
	CursorPageDtoConfigAuditEntryView,
	IdentityProviderView,
	IntegrationCatalogEntry,
	FailedEvent,
	ModelAssignment,
	NotificationPreferences,
	OffsetPageDtoSyncJob,
	OffsetPageDtoReviewSummary,
	OperatorStatement,
	OutlineCollection,
	OutlineApiKeyStatus,
	PasskeyStatus,
	PersonalAiReadiness,
	ProductFeedbackSharing,
	PublicActivityChoice,
	PublicActivityPolicy,
	PublicActivityWorkspaceSettings,
	SlackScopes,
	SlackChannelConsentEvent,
	SlackMonitoredChannel,
	SlackUserPreferences,
	SupportResources,
	SyncJob,
	SyncResourceState,
	SyncResourceCount,
	UserSettings,
	Workspace,
	WorkspaceOverview,
	WorkspaceLlmSettings,
	WorkspaceLlmConnection,
	WorkspaceLlmProbeResult,
	WorkspaceLlmUsageReport,
	WorkspaceMembership,
	WorkspaceNotice,
	WorkspaceOnboarding,
	WorkspaceOnboardingLink,
	WorkspaceOnboardingSettings,
	WorkspacePasskeyPolicy,
	WorkspaceProviders,
} from "@/api/types.gen";
import {
	zDataHandlingTier,
	zGetStartedRequest,
	zModelAssignmentRequest,
	zModelPurpose,
	zTriggerSyncJobRequest,
	zUpdateOutlineCollectionStateRequest,
	zUpdateSlackChannelConsentRequest,
	zUpdateUserSettings,
	zUpdateWorkspaceNameRequest,
	zUpdateWorkspaceLlmConnectionRequest,
	zUpdateWorkspacePasskeyPolicy,
	zUpdateWorkspacePublicActivityRequest,
	zUpdateWorkspaceStatusRequest,
	zWorkspaceOnboardingSettings,
} from "@/api/zod.gen";
import { dayOfMonth, eurRate, usageReport } from "@/areas/ai-models/admin/usage/fixtures";
import { servedAlone } from "@/areas/ai-models/admin/workspace-llm/fixtures";
import type { Wire } from "@/lib/dates";
import { definitionOf, mockPracticeOf } from "@/mocks/fixtures/practice";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";

const ws = `*/workspaces/${WORKSPACE}`;
const harbourSlug = harbourCourse.slug;
const harbourAddress = `*/workspaces/${harbourSlug}`;
const seminarAddress = `*/workspaces/${seminarCourse.slug}`;
const githubSyncedAt = minutesAgo(4).toISOString();
const outlineSyncedAt = minutesAgo(38).toISOString();
const outlineAccount = {
	providerType: "OUTLINE",
	registrationId: "outline",
	displayName: "Outline",
	baseUrl: "https://outline.example",
} satisfies IdentityProviderView;

function outlineOnboardingLink(connectionId: number, teamName: string): WorkspaceOnboardingLink {
	return {
		providerType: outlineAccount.providerType,
		registrationId: outlineAccount.registrationId,
		displayName: outlineAccount.displayName,
		teamName,
		connectionId,
		available: true,
		linked: false,
		required: false,
	};
}

const integrations: Wire<IntegrationCatalogEntry>[] = [
	{
		kind: "GITHUB",
		displayName: "GitHub",
		connectionId: 1,
		connectionState: "ACTIVE",
		credentialsStored: false,
		managedAtProvider: true,
		nextAction: "SYNC",
	},
	{
		kind: "SLACK",
		displayName: "Slack",
		connectionId: 2,
		connectionState: "ACTIVE",
		credentialsStored: true,
		managedAtProvider: false,
		nextAction: "RECONNECT",
		problem: { type: "CREDENTIAL_REFUSED", action: "RECONNECT", since: story.slackRefusedSince },
	},
	{
		kind: "OUTLINE",
		displayName: "Outline",
		connectionId: 3,
		connectionState: "ACTIVE",
		credentialsStored: true,
		managedAtProvider: false,
		nextAction: "SYNC",
	},
];
if (orbitCourse.work.some(({ item }) => item.provider === "FIGMA")) {
	integrations.push({
		kind: "FIGMA",
		displayName: "Figma",
		credentialsStored: false,
		managedAtProvider: false,
		nextAction: "NONE",
	});
}

const githubConnection: Wire<ConnectionDetail> = {
	id: 1,
	kind: "GITHUB",
	family: "SCM",
	state: "ACTIVE",
	etag: '"1"',
	createdAt: daysAgo(2),
	updatedAt: daysAgo(1),
};

const connections: Wire<ConnectionSummary>[] = [
	githubConnection,
	{
		id: 2,
		kind: "SLACK",
		family: "MESSAGING",
		state: "ACTIVE",
		etag: '"1"',
		createdAt: daysAgo(2),
		updatedAt: story.slackRefusedSince,
		problem: { type: "CREDENTIAL_REFUSED", action: "RECONNECT", since: story.slackRefusedSince },
	},
	{
		id: 3,
		kind: "OUTLINE",
		family: "DOCUMENTATION",
		displayName: "Orbit Labs Outline",
		state: "ACTIVE",
		etag: '"1"',
		createdAt: daysAgo(11),
		updatedAt: daysAgo(1),
	},
];

const harbourWorkspace = workspaceListItem(harbourSlug, {
	id: 3,
	accountLogin: "harbour-course",
	createdAt: new Date(daysAgo(60)),
	displayName: harbourCourse.name,
	practicesEnabled: true,
	workspaceAddress: `https://hephaestus.example/w/${harbourSlug}`,
});

const seminarWorkspace = workspaceListItem(seminarCourse.slug, {
	id: 2,
	accountLogin: "thesis-seminar",
	displayName: seminarCourse.name,
	providerType: undefined,
	createdAt: new Date(daysAgo(60)),
	practicesEnabled: true,
	workspaceAddress: `https://hephaestus.example/w/${seminarCourse.slug}`,
});
const workspaceDetail: Wire<Workspace> = {
	accountLogin: "orbit-labs",
	createdAt: daysAgo(120),
	displayName: orbitCourse.name,
	id: 1,
	kind: "GITHUB",
	practiceReviewEventEnabled: true,
	practiceReviewRequestEnabled: true,
	practicesEnabled: true,
	providerType: "GITHUB",
	boardReviewsEnabled: false,
	publicActivityEnabled: false,
	status: "ACTIVE",

	updatedAt: daysAgo(2),
	workspaceAddress: `https://hephaestus.example/w/${WORKSPACE}`,
	workspaceSlug: WORKSPACE,
};
const seminarDetail: Wire<Workspace> = {
	...workspaceDetail,
	id: seminarWorkspace.id,
	accountLogin: seminarWorkspace.accountLogin,
	displayName: seminarWorkspace.displayName,
	workspaceSlug: seminarWorkspace.workspaceSlug,
	workspaceAddress: seminarWorkspace.workspaceAddress,
	kind: undefined,
	providerType: undefined,
	createdAt: daysAgo(60),
	practiceReviewEventEnabled: false,
	practiceReviewRequestEnabled: true,
	publicActivityEnabled: false,

	updatedAt: outlineSyncedAt,
};

function outlineCollection(
	collection: { name: string; documentCount: number; urlId: string },
	index: number,
): Wire<OutlineCollection> {
	const memberId = String(index).padStart(12, "0");
	return {
		...collection,
		id: `00000000-0000-4000-8001-${memberId}`,
		collectionId: `00000000-0000-4000-8002-${memberId}`,
		createdAt: daysAgo(11),
		lastSyncedAt: outlineSyncedAt,
		description: null,
		color: null,
		icon: null,
		documentsUpstream: collection.documentCount,
		exportsSkippedForBudget: 0,
		lastSyncError: null,
		state: "ENABLED",
		syncStatus: "COMPLETE",
	};
}

const outlineCollections = [
	{ name: "Team handbook", documentCount: 14, urlId: "team-handbook" },
	{ name: "Design notes", documentCount: 8, urlId: "design-notes" },
].map(outlineCollection);

function outlineResource(
	collection: Wire<OutlineCollection>,
	index: number,
): Wire<SyncResourceState> {
	return {
		id: index + 1,
		externalId: collection.collectionId,
		type: "COLLECTION",
		name: collection.name ?? collection.collectionId,
		state: "ENABLED",
		freshness: "FRESH",
		lastSyncedAt: outlineSyncedAt,
		itemCount: collection.documentCount,
		counts: [
			{
				key: "documents",
				label: "Documents",
				count: collection.documentCount,
				lastSyncedAt: outlineSyncedAt,
				freshness: "FRESH",
			},
		],
	};
}

const outlineResources = outlineCollections.map(outlineResource);

const outlineSync: Wire<ConnectionSyncStatus> = {
	connectionId: 3,
	connectionState: "ACTIVE",
	kind: "OUTLINE",
	health: "HEALTHY",
	resourceCounts: { total: outlineResources.length, errored: 0, pending: 0, stale: 0 },
	backfillSupported: false,
	freshness: "FRESH",
	lastSuccessfulSyncAt: outlineSyncedAt,
};

const seminarConnection: Wire<ConnectionSummary> = {
	id: 21,
	kind: "OUTLINE",
	family: "DOCUMENTATION",
	displayName: "Thesis Seminar Outline",
	state: "ACTIVE",
	etag: '"1"',
	createdAt: daysAgo(42),
	updatedAt: outlineSyncedAt,
};

const seminarCollectionCounts = new Map<string, number>();
for (const { item } of seminarCourse.work) {
	if (item.container !== undefined) {
		seminarCollectionCounts.set(
			item.container,
			(seminarCollectionCounts.get(item.container) ?? 0) + 1,
		);
	}
}
const seminarCollections = Array.from(seminarCollectionCounts, ([name, documentCount], index) =>
	outlineCollection({ name, documentCount, urlId: name.toLowerCase() }, 21 + index),
);
const seminarResources = seminarCollections.map(outlineResource);
const seminarFinishedReviews = seminarCourse.reviews.filter(
	(review) => review.status === "COMPLETE" || review.status === "PARTIAL",
);

const seminarLatestReview: Wire<OffsetPageDtoReviewSummary> = {
	content: seminarFinishedReviews.slice(0, 1).map((review) => ({
		...review,
		activeJobCount: 0,
		audience: "OPERATIONAL",
		batchId: null,
		change: null,
		contentState: "SHOWN",
		coverage: [],
		feedback: {
			delivered: 0,
			failed: 0,
			ready: 0,
			rejected: 0,
			replaced: 0,
			unconfirmed: 0,
			withheld: 0,
		},
		feedbackAfterReview: null,
		itemVersion: null,
		jobCount: 1,
		kind: "ITEM",
		model: orbitCourse.models.review,
		orderedAt: review.createdAt,
		practices: [],
		progress: null,
		results: null,
		reviewedVersion: null,
		sealedAt: review.completedAt,
		setup: null,
		startedBy: null,
		stopReason: null,
		versionKind: "ITEM_REVISION",
	})),
	page: 0,
	size: 1,
	totalElements: seminarFinishedReviews.length,
	totalPages: seminarFinishedReviews.length,
};

const repositoryColumns = [
	{ key: "issues", label: "Issues", count: 36 },
	{ key: "pullRequests", label: "Pull requests", count: 73 },
	{ key: "issueComments", label: "Issue comments", count: 95 },
	{ key: "reviews", label: "Reviews", count: 89 },
	{ key: "reviewComments", label: "Review comments", count: 154 },
	{ key: "commits", label: "Commits", count: 281 },
] satisfies Pick<SyncResourceCount, "key" | "label" | "count">[];

const resources: Wire<SyncResourceState>[] = story.repositories.map((name, offset) => {
	const counts = repositoryColumns.map((column) => {
		const stale = offset === 1 && column.key === "reviewComments";
		return {
			...column,
			count: Math.floor(column.count / (offset + 1)),
			lastSyncedAt: stale ? daysAgo(2) : githubSyncedAt,
			freshness: stale ? "STALE" : "FRESH",
		} satisfies Wire<SyncResourceCount>;
	});
	return {
		id: offset + 1,
		externalId: name,
		type: "REPOSITORY",
		name,
		state: "SYNCED",
		freshness: "FRESH",
		lastSyncedAt: githubSyncedAt,
		itemCount: counts.reduce((total, column) => total + column.count, 0),
		counts,
	};
});

const githubSync: Wire<ConnectionSyncStatus> = {
	connectionId: 1,
	connectionState: "ACTIVE",
	kind: "GITHUB",
	health: "HEALTHY",
	resourceCounts: { total: resources.length, errored: 0, pending: 0, stale: 0 },
	backfillSupported: true,
	freshness: "FRESH",
	lastSuccessfulSyncAt: githubSyncedAt,
	lastEventProcessedAt: minutesAgo(1).toISOString(),
};

const channels: Wire<SlackMonitoredChannel>[] = ["engineering", "help-with-reviews"].map(
	(channelName, index) => ({
		id: `channel-${index + 1}`,
		channelName,
		slackChannelId: `C1ORBIT${index + 1}`,
		slackTeamId: "T1ORBIT",
		consentState: "ACTIVE",
		createdAt: daysAgo(28),
		consentAnnouncedAt: daysAgo(28),
	}),
);

const channelResources: Wire<SyncResourceState>[] = channels.map((channel, index) => ({
	id: index + 1,
	externalId: channel.slackChannelId,
	type: "CHANNEL",
	name: `#${channel.channelName ?? channel.slackChannelId}`,
	state: "ACTIVE",
	freshness: "STALE",
	lastSyncedAt: daysAgo(1),
	itemCount: [214, 87][index],
	counts: [],
}));

const slackSync: Wire<ConnectionSyncStatus> = {
	connectionId: 2,
	connectionState: "ACTIVE",
	kind: "SLACK",
	health: "DEGRADED",
	resourceCounts: { total: channels.length, errored: 0, pending: 0, stale: channels.length },
	backfillSupported: false,
	freshness: "STALE",
	lastSuccessfulSyncAt: daysAgo(1),
};

const notices: Wire<WorkspaceNotice>[] = [
	{
		tool: "SLACK",
		cause: "CREDENTIAL_REFUSED",
		action: "RECONNECT",
		openedAt: story.slackRefusedSince,
	},
	{
		tool: "GITHUB",
		cause: "WEBHOOK_UNAVAILABLE",
		action: "GRANT_WEBHOOK_ACCESS",
		openedAt: daysAgo(5),
		closedAt: daysAgo(4),
	},
];

const failedEvents: Wire<FailedEvent>[] = [
	{
		id: 31,
		provider: "GITHUB",
		errorClass: "java.lang.IllegalStateException",
		receivedAt: daysAgo(1),
		failedAt: daysAgo(1),
	},
];

const emptyJobs: OffsetPageDtoSyncJob = {
	content: [],
	page: 0,
	size: 20,
	totalElements: 0,
	totalPages: 0,
};

const recentJobs: Wire<SyncJob>[] = [
	{
		id: 41,
		type: "RECONCILIATION",
		status: "SUCCEEDED",
		trigger: "SCHEDULED",
		createdAt: minutesAgo(7).toISOString(),
		startedAt: minutesAgo(7).toISOString(),
		finishedAt: githubSyncedAt,
		cancelRequested: false,
		itemsProcessed: resources.length,
		itemsTotal: resources.length,
	},
	{
		id: 38,
		type: "RECONCILIATION",
		status: "FAILED",
		trigger: "SCHEDULED",
		createdAt: daysAgo(2),
		startedAt: daysAgo(2),
		finishedAt: minutesAgo(2 * 1440 - 5).toISOString(),
		cancelRequested: false,
		errorSummary: "GitHub did not return review comments.",
	},
];

function failure(status: number, title: string) {
	return HttpResponse.json({ status, title }, { status });
}

function connectionSyncHandlers(
	address: string,
	status: Wire<ConnectionSyncStatus>,
	canAdminister: boolean,
	history: Wire<SyncJob>[] = [],
) {
	const base = `${address}/connections/${status.connectionId}/sync`;
	const jobs = [...history];
	let running: Wire<SyncJob> | undefined;
	return [
		http.get(base, () =>
			canAdminister
				? HttpResponse.json({
						...status,
						successfulDays: [16, 19, 12, 17, 14, 9, 10].map((amount, index) => ({
							amount,
							day: `${daysAgo(index).slice(0, 10)}T00:00:00.000Z`,
						})),
						activeJob: running,
						lastJob: history[0],
					})
				: failure(403, "Workspace administration is required"),
		),
		http.get(`${base}/jobs`, () =>
			canAdminister
				? HttpResponse.json({
						...emptyJobs,
						content: jobs,
						totalElements: jobs.length,
						totalPages: jobs.length === 0 ? 0 : 1,
					})
				: failure(403, "Workspace administration is required"),
		),
		http.post(`${base}/jobs`, async ({ request }) => {
			if (!canAdminister) {
				return failure(403, "Workspace administration is required");
			}
			const body = zTriggerSyncJobRequest.safeParse(await request.json());
			if (!body.success) {
				return failure(400, "A sync type is required");
			}
			if (
				body.data.type === "INITIAL" ||
				(body.data.type === "BACKFILL" && !status.backfillSupported)
			) {
				return failure(409, "This connection does not support that sync type");
			}
			if (running !== undefined) {
				return running.type === body.data.type
					? HttpResponse.json(running)
					: failure(409, "Another type of sync is running");
			}
			running = {
				id: 42,
				type: body.data.type,
				status: "PENDING",
				trigger: "MANUAL",
				createdAt: NOW.toISOString(),
				cancelRequested: false,
			};
			jobs.unshift(running);
			return HttpResponse.json(running, { status: 202 });
		}),
	];
}

function outlineDisconnectHandlers(
	address: string,
	initialCatalog: Wire<IntegrationCatalogEntry>[],
	initialConnections: readonly Wire<ConnectionSummary>[],
	outlineId: number,
	canAdminister: boolean,
) {
	let disconnected = false;
	return [
		http.get(`${address}/connections/catalog`, () => {
			if (!canAdminister) {
				return failure(403, "Workspace administration is required");
			}
			return HttpResponse.json(
				initialCatalog.map((entry) => {
					if (entry.connectionId !== outlineId || !disconnected) {
						return entry;
					}
					return {
						...entry,
						nextAction: "NONE",
						noActionReason: "ERASING",
						connectionState: "DISCONNECTED",
						credentialsStored: false,
					} satisfies Wire<IntegrationCatalogEntry>;
				}),
			);
		}),
		http.get(`${address}/connections`, () => {
			if (!canAdminister) {
				return failure(403, "Workspace administration is required");
			}
			return HttpResponse.json(
				initialConnections.map((entry) =>
					entry.id === outlineId && disconnected ? { ...entry, state: "DISCONNECTED" } : entry,
				),
			);
		}),
		http.delete(`${address}/connections/${outlineId}`, ({ request }) => {
			if (!canAdminister) {
				return failure(403, "Workspace administration is required");
			}
			const tag = request.headers.get("If-Match");
			if (tag === null) {
				return failure(428, "A connection version is required");
			}
			const connection = initialConnections.find(({ id }) => id === outlineId);
			if (disconnected || tag !== connection?.etag) {
				return failure(412, "The connection changed");
			}
			disconnected = true;
			return new HttpResponse(null, { status: 204 });
		}),
	];
}

function workspaceLifecycle(address: string, initial: Wire<Workspace>, canAdminister: boolean) {
	let detail = initial;
	return {
		detail: () => detail,
		changed: () => detail !== initial,
		handlers: [
			http.get(address, () => HttpResponse.json(detail)),
			http.patch(`${address}/name`, async ({ request }) => {
				if (!canAdminister) {
					return failure(403, "Workspace administration is required");
				}
				const body = zUpdateWorkspaceNameRequest.safeParse(await request.json());
				if (!body.success) {
					return failure(400, "A workspace name is required");
				}
				const displayName = body.data.displayName.trim();
				if (displayName.length === 0 || body.data.displayName.length > 120) {
					return failure(400, "A workspace name must contain 1 to 120 characters");
				}
				detail = { ...detail, displayName, updatedAt: NOW.toISOString() };
				return HttpResponse.json(detail);
			}),
			http.patch(`${address}/status`, async ({ request }) => {
				if (!canAdminister) {
					return failure(403, "Workspace administration is required");
				}
				const body = zUpdateWorkspaceStatusRequest.safeParse(await request.json());
				if (!body.success) {
					return failure(400, "A workspace status is required");
				}
				detail = { ...detail, status: body.data.status, updatedAt: NOW.toISOString() };
				return HttpResponse.json(detail);
			}),
		],
	};
}

function slackChannelHandlers(canAdminister: boolean, instanceAdmin: boolean) {
	const monitored = new Map(channels.map((channel) => [channel.slackChannelId, channel]));
	const events: Wire<SlackChannelConsentEvent>[] = channels.map(
		(channel, index) =>
			({
				id: String(index + 1),
				slackChannelId: channel.slackChannelId,
				fromState: null,
				toState: channel.consentState,
				actorAccountId: String(story.people.theo.id),
				createdAt: channel.createdAt,
				reason: null,
			}) satisfies Wire<SlackChannelConsentEvent>,
	);
	const address = `${ws}/slack/channels`;
	return [
		http.get(address, () =>
			canAdminister
				? HttpResponse.json([...monitored.values()])
				: failure(403, "Workspace administration is required"),
		),
		http.get(`${address}/:channelId/consent-events`, ({ params }) =>
			canAdminister
				? HttpResponse.json(
						events.filter(({ slackChannelId }) => slackChannelId === params.channelId),
					)
				: failure(403, "Workspace administration is required"),
		),
		http.patch(`${address}/:channelId`, async ({ params, request }) => {
			if (!canAdminister) {
				return failure(403, "Workspace administration is required");
			}
			const body = zUpdateSlackChannelConsentRequest.safeParse(await request.json());
			const channel = monitored.get(String(params.channelId));
			if (!body.success) {
				return failure(400, "A channel consent state is required");
			}
			if (channel === undefined) {
				return failure(404, "Channel not found");
			}
			const updated = { ...channel, consentState: body.data.consentState };
			monitored.set(channel.slackChannelId, updated);
			events.unshift({
				id: String(events.length + 1),
				slackChannelId: channel.slackChannelId,
				fromState: channel.consentState,
				toState: body.data.consentState,
				actorAccountId: String(instanceAdmin ? story.people.ines.id : story.people.theo.id),
				createdAt: NOW.toISOString(),
				reason: body.data.reason ?? null,
			});
			return HttpResponse.json(updated);
		}),
	];
}

function outlineCollectionHandlers(
	address: string,
	initial: readonly Wire<OutlineCollection>[],
	canAdminister: boolean,
) {
	const collections = new Map(initial.map((collection) => [collection.collectionId, collection]));
	return [
		http.get(`${address}/outline/collections`, () =>
			canAdminister
				? HttpResponse.json([...collections.values()])
				: failure(403, "Workspace administration is required"),
		),
		http.patch(`${address}/outline/collections/:collectionId`, async ({ params, request }) => {
			if (!canAdminister) {
				return failure(403, "Workspace administration is required");
			}
			const body = zUpdateOutlineCollectionStateRequest.safeParse(await request.json());
			if (!body.success) {
				return failure(400, "A collection state is required");
			}
			const id = String(params.collectionId);
			const collection = collections.get(id);
			if (collection === undefined) {
				return failure(404, "Collection not found");
			}
			const updated = { ...collection, state: body.data.state };
			collections.set(id, updated);
			return HttpResponse.json(updated);
		}),
	];
}

function accountSettings() {
	let settings: UserSettings = { timeZone: null, practiceFeedbackDeliveryEnabled: true };
	return [
		http.get("*/identity-providers", () =>
			HttpResponse.json([
				{
					registrationId: "github",
					providerType: "GITHUB",
					displayName: "GitHub",
					baseUrl: "https://github.com",
				},
				outlineAccount,
			] satisfies IdentityProviderView[]),
		),
		http.get("*/operator", () =>
			HttpResponse.json({
				name: story.people.ines.name,
				notEmployer: false,
			} satisfies OperatorStatement),
		),
		http.get("*/product-feedback/sharing", () =>
			HttpResponse.json({ filesToGitHub: false, mention: false } satisfies ProductFeedbackSharing),
		),
		http.get("*/user/ai-choice", () =>
			HttpResponse.json({
				choice: "IN_HOUSE_ONLY",
				updatedAt: daysAgo(2),
			} satisfies Wire<AccountAiChoice>),
		),
		http.get("*/user/personal-ai", () =>
			HttpResponse.json({ readiness: "CONFIRM_SCOPE" } satisfies PersonalAiReadiness),
		),
		http.get("*/user/settings", () => HttpResponse.json(settings)),
		http.post("*/user/settings", async ({ request }) => {
			const body = zUpdateUserSettings.safeParse(await request.json());
			if (!body.success) {
				return failure(400, "The account settings are invalid");
			}
			const timeZone = body.data.timeZone?.trim();
			settings = {
				timeZone: timeZone === "" ? null : (timeZone ?? settings.timeZone),
				practiceFeedbackDeliveryEnabled: body.data.practiceFeedbackDeliveryEnabled,
			};
			return HttpResponse.json(settings);
		}),
		http.get("*/user/notification-preferences", () =>
			HttpResponse.json({
				deliveryConfigured: true,
				emailAvailable: true,
				etag: '"1"',
				productFeedback: false,
				productFeedbackUpdates: true,
				workspaceAlerts: true,
			} satisfies NotificationPreferences),
		),
		http.get("*/user/passkeys", () =>
			HttpResponse.json({
				assuranceEnforced: true,
				credentials: [],
				instanceAdminRequired: false,
				protectionEnabled: false,
				recoveryRequired: false,
				verified: true,
				workspaceAdminRequired: false,
			} satisfies PasskeyStatus),
		),
		http.get("*/user/public-activity", () =>
			HttpResponse.json({ visible: false } satisfies PublicActivityChoice),
		),
		http.get("*/user/identities", () => HttpResponse.json([])),
		http.get("*/user/person-data-deliveries", () => HttpResponse.json([])),
		http.get("*/user/sessions", () => HttpResponse.json([])),
		http.get("*/user/slack/preferences", () =>
			HttpResponse.json({
				workspaces: [
					{
						workspaceSlug: WORKSPACE,
						workspaceName: story.workspaces.orbit.name,
						slackTeamId: "T1ORBIT",
						slackTeamName: story.workspaces.orbit.name,
						slackAccountConnected: true,
						removed: false,
						channelMessagesAllowed: true,
						activeMonitoredChannelCount: channels.length,
						bindingRevision: "1",
						personalContext: { granted: true, termsVersion: 1 },
					},
				],
			} satisfies SlackUserPreferences),
		),
		http.get("*/workspaces/providers", () =>
			HttpResponse.json({
				available: [
					{ kind: "GITHUB", setupUrl: "https://github.com/apps/hephaestus/installations/new" },
				],
			} satisfies WorkspaceProviders),
		),
	];
}

const auditEntry: Wire<ConfigAuditEntryView> = {
	id: 1,
	actorAccountId: story.people.theo.id,
	actor: { id: story.people.theo.id, displayName: story.people.theo.name },
	actorKind: "USER",
	action: "UPDATED",
	entityType: "WORKSPACE_FEATURES",
	changedKeys: ["displayName"],
	newValue: JSON.stringify({ displayName: story.workspaces.orbit.name }),
	occurredAt: daysAgo(2),
	elevatedViaInstanceAdmin: false,
};

const currentMonth = NOW.toISOString().slice(0, 7);
const rates = {
	per1mInputUsd: 2,
	per1mOutputUsd: 8,
	per1mCacheReadUsd: 0.5,
	per1mCacheWriteUsd: 2.5,
};
const modelNames = [
	["PRACTICE_REVIEW", orbitCourse.models.review],
	["CONVERSATION", orbitCourse.models.chat],
] as const;
const availableModels = Array.from(
	new Set(modelNames.map(([, name]) => name)),
	(name, index) =>
		({
			id: index + 1,
			displayName: name,
			connectionDisplayName: "OpenAI",
			brand: "OPENAI",
			dataHandlingTier: "CLOUD",
			scope: "SHARED",

			pricingMode: "PRICED",
			...rates,
		}) satisfies AvailableLlmModel,
);
const modelAssignments = modelNames.map(
	([purpose, name]) =>
		({
			purpose,
			instanceModelId: availableModels.find((model) => model.displayName === name)?.id,
			dataHandlingTier: "CLOUD",
			enabled: true,
			ready: true,
			servedTiers: servedAlone(purpose, "CLOUD"),
		}) satisfies ModelAssignment,
);

function modelAssignmentHandlers(address: string, canAdminister: boolean) {
	const assignments: ModelAssignment[] = [...modelAssignments];
	const route = `${address}/model-assignments`;
	function binding(request: Request, rawPurpose: unknown) {
		const purpose = zModelPurpose.safeParse(rawPurpose);
		const tier = zDataHandlingTier.safeParse(
			new URL(request.url).searchParams.get("dataHandlingTier"),
		);
		if (!purpose.success || !tier.success) {
			return;
		}
		const index = assignments.findIndex(
			(assignment) =>
				assignment.purpose === purpose.data && assignment.dataHandlingTier === tier.data,
		);
		return { purpose: purpose.data, dataHandlingTier: tier.data, index };
	}
	return [
		http.get(route, () =>
			canAdminister
				? HttpResponse.json(assignments)
				: failure(403, "Workspace administration is required"),
		),
		http.put(`${route}/:purpose`, async ({ params, request }) => {
			if (!canAdminister) {
				return failure(403, "Workspace administration is required");
			}
			const target = binding(request, params.purpose);
			const body = zModelAssignmentRequest.safeParse(await request.json());
			if (target === undefined || !body.success) {
				return failure(400, "A model and purpose are required");
			}
			const model = availableModels.find(
				({ id, dataHandlingTier }) =>
					id === body.data.instanceModelId && dataHandlingTier === target.dataHandlingTier,
			);
			if (model === undefined) {
				return failure(404, "Model not found");
			}
			const enabled = body.data.enabled ?? true;
			const assignment: ModelAssignment = {
				purpose: target.purpose,
				dataHandlingTier: target.dataHandlingTier,
				instanceModelId: model.id,
				timeoutSeconds: body.data.timeoutSeconds,
				enabled,
				ready: enabled,
				servedTiers: enabled ? servedAlone(target.purpose, target.dataHandlingTier) : [],
			};
			if (target.index === -1) {
				assignments.push(assignment);
			} else {
				assignments[target.index] = assignment;
			}
			return HttpResponse.json(assignment);
		}),
		http.delete(`${route}/:purpose`, ({ params, request }) => {
			if (!canAdminister) {
				return failure(403, "Workspace administration is required");
			}
			const target = binding(request, params.purpose);
			if (target === undefined) {
				return failure(400, "A model purpose is required");
			}
			if (target.index !== -1) {
				assignments.splice(target.index, 1);
			}
			return new HttpResponse(null, { status: 204 });
		}),
	];
}

function firstVisitHandlers(
	address: string,
	workspaceName: string,
	links: WorkspaceOnboardingLink[],
	canAdminister: boolean,
	owner: boolean,
	includeMemberPreference = false,
) {
	let settings: WorkspaceOnboardingSettings = {
		enabled: false,
		requiredConnectionIds: [],
		revision: 1,
	};
	let getStartedHidden = true;
	const memberState = (): WorkspaceOnboarding => ({
		workspaceName,
		getStartedHidden,
		enabled: settings.enabled,
		aiOptions: [],
		links: links.map((link) => ({
			...link,
			required: settings.requiredConnectionIds.includes(link.connectionId),
		})),
		needsSetup: settings.enabled && settings.requiredConnectionIds.length > 0,
	});
	return [
		http.get(`${address}/onboarding/settings`, () =>
			canAdminister
				? HttpResponse.json(settings)
				: failure(403, "Workspace administration is required"),
		),
		http.get(`${address}/onboarding/settings/links`, () =>
			canAdminister
				? HttpResponse.json(
						links.map((link) => ({
							...link,
							required: settings.requiredConnectionIds.includes(link.connectionId),
						})),
					)
				: failure(403, "Workspace administration is required"),
		),
		http.put(`${address}/onboarding/settings`, async ({ request }) => {
			if (!owner) {
				return failure(403, "A workspace owner is required");
			}
			const body = zWorkspaceOnboardingSettings.safeParse(await request.json());
			if (!body.success) {
				return failure(400, "First visit settings are required");
			}
			if (body.data.revision !== settings.revision) {
				return failure(409, "First visit settings changed");
			}
			if (
				body.data.requiredConnectionIds.some(
					(id) => !links.some(({ available, connectionId }) => available && connectionId === id),
				)
			) {
				return failure(400, "A selected account link is unavailable");
			}
			settings = { ...body.data, revision: settings.revision + 1 };
			return HttpResponse.json(settings);
		}),
		...(includeMemberPreference
			? [
					http.get(`${address}/onboarding/me`, () => HttpResponse.json(memberState())),
					http.put(`${address}/onboarding/me/get-started`, async ({ request }) => {
						const body = zGetStartedRequest.safeParse(await request.json());
						if (!body.success) {
							return failure(400, "The checklist preference is required");
						}
						getStartedHidden = body.data.hidden;
						return HttpResponse.json(memberState());
					}),
				]
			: []),
	];
}

function passkeyPolicyHandlers(address: string, canAdminister: boolean) {
	let policy: WorkspacePasskeyPolicy = {
		required: false,
		assuranceEnforced: true,
		instanceRequired: false,
	};
	return [
		http.get(`${address}/passkey-policy`, () =>
			canAdminister
				? HttpResponse.json(policy)
				: failure(403, "Workspace administration is required"),
		),
		http.patch(`${address}/passkey-policy`, async ({ request }) => {
			if (!canAdminister) {
				return failure(403, "Workspace administration is required");
			}
			const body = zUpdateWorkspacePasskeyPolicy.safeParse(await request.json());
			if (!body.success) {
				return failure(400, "A passkey policy is required");
			}
			policy = { ...policy, required: body.data.required };
			return HttpResponse.json(policy);
		}),
	];
}

const workspaceProvider: Wire<WorkspaceLlmConnection> = {
	id: 10,
	slug: "orbit-ai",
	displayName: "Orbit AI provider",
	baseUrl: "https://models.orbit.example/v1",
	apiProtocol: "openai-completions",
	authMode: "BEARER",
	enabled: true,
	hasApiKey: true,
	createdAt: daysAgo(21),
};

function providerHandlers(canAdminister: boolean) {
	let provider: Wire<WorkspaceLlmConnection> | undefined = workspaceProvider;
	const address = `${ws}/llm/connections`;
	return [
		http.get(address, () =>
			canAdminister
				? HttpResponse.json(provider === undefined ? [] : [provider])
				: failure(403, "Workspace administration is required"),
		),
		http.patch(`${address}/${workspaceProvider.id}`, async ({ request }) => {
			if (!canAdminister) {
				return failure(403, "Workspace administration is required");
			}
			if (provider === undefined) {
				return failure(404, "Provider not found");
			}
			const body = zUpdateWorkspaceLlmConnectionRequest.safeParse(await request.json());
			if (!body.success) {
				return failure(400, "The provider settings are invalid");
			}
			provider = {
				...provider,
				displayName: body.data.displayName ?? provider.displayName,
				enabled: body.data.enabled ?? provider.enabled,
				hasApiKey:
					body.data.clearApiKey !== true && (body.data.apiKey !== undefined || provider.hasApiKey),
			};
			return HttpResponse.json(provider);
		}),
		http.post(`${address}/${workspaceProvider.id}/probe`, () =>
			canAdminister
				? HttpResponse.json({
						reachable: false,
						modelCount: 0,
						message: "Testing a provider requires a live connection.",
					} satisfies WorkspaceLlmProbeResult)
				: failure(403, "Workspace administration is required"),
		),
		http.delete(`${address}/${workspaceProvider.id}`, () => {
			if (!canAdminister) {
				return failure(403, "Workspace administration is required");
			}
			if (provider === undefined) {
				return failure(404, "Provider not found");
			}
			provider = undefined;
			return new HttpResponse(null, { status: 204 });
		}),
	];
}

const otherUses = [
	{ jobType: "CONVERSATION_TURN", date: daysAgo(1), cents: 84, events: 9, calls: 11 },
	{ jobType: "REPORT_DRAFT", date: daysAgo(2), cents: 38, events: 2, calls: 3 },
];

function tokenCounts(cents: number, events: number) {
	// These fixture rates charge seven cents per use for output and cache tokens.
	return {
		inputTokens: (cents - 7 * events) * 5000,
		outputTokens: 5000 * events,
		cacheReadTokens: 40_000 * events,
		cacheWriteTokens: 4000 * events,
		reasoningTokens: 1000 * events,
	};
}

function resourceHandlers(
	address: string,
	course: typeof orbitCourse | typeof seminarCourse,
	canAdminister: boolean,
) {
	const ledger: Wire<PeriodModelUsage>[] = [];
	for (const review of course.reviews) {
		if (review.completedAt == null || review.costCents <= 0) {
			continue;
		}
		const observed = course.observations.filter((item) => item.reviewId === review.id);
		ledger.push({
			day: `${review.completedAt.slice(0, 10)}T00:00:00.000Z`,
			operation: "REVIEW",
			funding: "INSTANCE",
			model: orbitCourse.models.review,
			reviewId: review.id,
			itemKind: review.item.kind,
			practice: observed.length === 1 ? observed[0]?.practice.name : undefined,
			confirmedUsd: review.costCents / 100,
			unmeasured: 0,
			...tokenCounts(review.costCents, 1),
			failedUsd: review.status === "FAILED" ? review.costCents / 100 : 0,
		});
	}
	if (course === orbitCourse) {
		for (const use of otherUses) {
			ledger.push({
				day: `${use.date.slice(0, 10)}T00:00:00.000Z`,
				operation: use.jobType === "CONVERSATION_TURN" ? "MENTORING" : "OTHER",
				funding: "WORKSPACE",
				model: orbitCourse.models.chat,
				confirmedUsd: use.cents / 100,
				unmeasured: 0,
				...tokenCounts(use.cents, use.events),
			});
		}
	}
	function period(request: Request) {
		const query = new URL(request.url).searchParams;
		const from = query.get("from") ?? daysAgo(365);
		const to = query.get("to") ?? NOW.toISOString();
		const models = ledger.filter(
			(row) => Date.parse(row.day) >= Date.parse(from) && Date.parse(row.day) < Date.parse(to),
		);
		const totals = Array.from(
			Map.groupBy(models, (row) => row.funding),
			([funding, rows]) => ({
				funding,
				confirmedUsd: rows.reduce((n, row) => n + Math.round(row.confirmedUsd * 100), 0) / 100,
				unmeasured: 0,
			}),
		);
		return { from, to, models, totals, partialHistory: false };
	}
	const reply = (value: JsonBodyType) =>
		canAdminister ? HttpResponse.json(value) : new HttpResponse(null, { status: 403 });
	return [
		http.get(`${address}/llm/usage/period`, ({ request }) => reply(period(request))),
		http.get(`${address}/llm/usage/breakdown`, ({ request }) => reply(period(request))),
		http.get(`${address}/overview/mentoring`, ({ request }) => {
			const days = period(request).models.flatMap((row) => {
				const review = course.reviews.find((item) => item.id === row.reviewId);
				return review?.completedAt == null
					? []
					: [
							{
								day: row.day,
								operation: row.operation,
								state: "ENDED",
								amount: 1,
								retried: 0,
								elapsed: (Date.parse(review.completedAt) - Date.parse(review.createdAt)) / 1000,
							},
						];
			});
			return reply({
				days,
				asOf: NOW.toISOString(),
				turns: 0,
				knownParticipants: 0,
				active: [],
				testDays: [],
			});
		}),
		http.get(`${address}/llm/usage/recent-models`, () =>
			reply(
				ledger
					.filter(
						(row) => row.funding === "INSTANCE" && row.day.slice(0, 10) >= daysAgo(6).slice(0, 10),
					)
					.map((row) => ({
						...row,
						modelId: 1,
						scope: "SHARED",
						calls: 4,
						failures: 0,
						timedCalls: 0,
						costUsd: row.confirmedUsd,
						incompleteCost: false,
					})),
			),
		),
		http.get(`${address}/practices/reviews/feedback/latest-posts`, () => reply([])),
	];
}

function usage(month: string, seminar = false): WorkspaceLlmUsageReport {
	const days = new Map<string, { sharedCents: number; ownCents: number; events: number }>();
	const add = (date: string, sharedCents: number, ownCents: number, events: number) => {
		const day = date.slice(0, 10);
		const entry = days.get(day) ?? { sharedCents: 0, ownCents: 0, events: 0 };
		entry.sharedCents += sharedCents;
		entry.ownCents += ownCents;
		entry.events += events;
		days.set(day, entry);
	};
	let totalCents = 0;
	let events = 0;
	const reviews = seminar ? seminarCourse.reviews : orbitCourse.reviews;
	for (const { completedAt, costCents } of reviews) {
		if (completedAt === null || !completedAt.startsWith(month) || costCents <= 0) {
			continue;
		}
		add(completedAt, costCents, 0, 1);
		totalCents += costCents;
		events += 1;
	}
	const providerUses = seminar ? [] : otherUses.filter(({ date }) => date.startsWith(month));
	for (const use of providerUses) {
		add(use.date, 0, use.cents, use.events);
	}
	const byJobType: WorkspaceLlmUsageReport["byJobType"] = providerUses.map((use) => ({
		jobType: use.jobType,
		instanceTotalCostUsd: 0,
		ownProviderTotalCostUsd: use.cents / 100,
		unpricedEventCount: 0,
		events: use.events,
		totalCalls: use.calls,
		...tokenCounts(use.cents, use.events),
	}));
	if (events > 0) {
		byJobType.unshift({
			jobType: "PRACTICE_REVIEW",
			instanceTotalCostUsd: totalCents / 100,
			ownProviderTotalCostUsd: 0,
			unpricedEventCount: 0,
			events,
			totalCalls: 4 * events,
			...tokenCounts(totalCents, events),
		});
	}
	return {
		...usageReport(month),
		instanceMonthlyBudgetUsd: orbitCourse.models.sharedCapUsd,
		instanceTotalCostUsd: totalCents / 100,
		ownProviderInUse: !seminar,
		ownProviderBudgetChoice: seminar ? "NO_LIMIT" : "LIMIT",
		ownProviderMonthlyBudgetUsd: seminar ? undefined : 30,
		ownProviderTotalCostUsd: providerUses.reduce((sum, use) => sum + use.cents, 0) / 100,
		fx: { ...eurRate, rateDate: dayOfMonth(month, 6) },
		byDay: Array.from(days, ([day, entry]) => ({
			day: new Date(`${day}T00:00:00Z`),
			events: entry.events,
			instanceTotalCostUsd: entry.sharedCents / 100,
			ownProviderTotalCostUsd: entry.ownCents / 100,
			unpricedEventCount: 0,
		})).toSorted((left, right) => left.day.getTime() - right.day.getTime()),
		byJobType,
	};
}

function seminarHandlers(
	reply: (value: JsonBodyType) => HttpResponse<JsonBodyType>,
	canAdminister: boolean,
	owner: boolean,
) {
	const reviewUsage = usage(currentMonth, true);
	return [
		...outlineDisconnectHandlers(
			seminarAddress,
			[
				{
					nextAction: "SYNC",
					managedAtProvider: false,
					credentialsStored: true,
					connectionId: seminarConnection.id,
					connectionState: "ACTIVE",
					displayName: "Outline",
					kind: "OUTLINE",
				},
			],
			[seminarConnection],
			seminarConnection.id,
			canAdminister,
		),
		...connectionSyncHandlers(
			seminarAddress,
			{
				...outlineSync,
				connectionId: seminarConnection.id,
				resourceCounts: { ...outlineSync.resourceCounts, total: seminarResources.length },
			},
			canAdminister,
		),
		http.get(`${seminarAddress}/connections/21/sync/resources`, () => reply(seminarResources)),
		http.get(`${seminarAddress}/connections/21/provider-resource-cleanup`, () => reply(emptyJobs)),
		...outlineCollectionHandlers(seminarAddress, seminarCollections, canAdminister),
		http.get(`${seminarAddress}/outline/collections/candidates`, () => reply([])),
		http.get(`${seminarAddress}/connections/outline/api-key`, () =>
			reply({
				accepted: true,
				name: "Seminar reading key",
				lastActiveAt: outlineSyncedAt,
			} satisfies Wire<OutlineApiKeyStatus>),
		),
		http.get(`${seminarAddress}/notices`, () => reply([])),
		http.get(`${seminarAddress}/failed-events`, () => reply({ content: [] })),
		...modelAssignmentHandlers(seminarAddress, canAdminister),
		http.get(`${seminarAddress}/llm/available-models`, () => reply(availableModels)),
		http.get(`${seminarAddress}/llm/settings`, () =>
			reply({ ownProviderAllowed: false } satisfies WorkspaceLlmSettings),
		),
		http.get(`${seminarAddress}/llm/connections`, () => reply([])),
		http.get(`${seminarAddress}/llm/models`, () => reply([])),
		http.get(`${seminarAddress}/llm/usage`, ({ request }) =>
			reply(usage(new URL(request.url).searchParams.get("month") ?? currentMonth, true)),
		),
		http.get(`${seminarAddress}/config-audit`, () =>
			reply({ content: [] } satisfies Wire<CursorPageDtoConfigAuditEntryView>),
		),
		http.get(`${seminarAddress}/config-audit/count`, () => reply({ total: 0 })),
		http.get(`${seminarAddress}/support-resources`, () => reply({} satisfies SupportResources)),
		...firstVisitHandlers(
			seminarAddress,
			seminarCourse.name,
			[outlineOnboardingLink(seminarConnection.id, seminarCourse.name)],
			canAdminister,
			owner,
			true,
		),
		http.get(`${seminarAddress}/repositories`, () => HttpResponse.json([])),
		http.get(`${seminarAddress}/activity/hidden-contributors`, () => reply([])),
		http.get(`${seminarAddress}/public-activity`, () =>
			reply({
				enabled: false,
				allowSearchEngines: false,
				contributorsWithoutAccount: false,
			} satisfies PublicActivityWorkspaceSettings),
		),
		...passkeyPolicyHandlers(seminarAddress, canAdminister),
		http.get(`${seminarAddress}/mcp-grants`, () => reply([])),
		http.get(`${seminarAddress}/practices`, () =>
			reply(
				seminarCourse.practices.map((practice, index) =>
					mockPracticeOf({
						id: String(3000 + index),
						slug: practice.slug,
						kind: practice.itemKind,
						groupSlug: practice.group.slug,
						definition: definitionOf({ name: practice.name }),
					}),
				),
			),
		),
		http.get(`${seminarAddress}/practices/reviews`, ({ request }) =>
			new URL(request.url).searchParams.get("size") === "1"
				? reply(seminarLatestReview)
				: undefined,
		),
		http.get(`${seminarAddress}/overview`, () =>
			reply({
				checkedAt: NOW,
				reviews: { automatic: false, onRequest: true, sourceReady: true, faults: [] },
				integrations: { connected: ["OUTLINE"], faults: [] },
				practicesChosen: seminarCourse.practices.length > 0,
				firstReviewAvailable: seminarFinishedReviews.length > 0,
				models: {
					reviewReady: true,
					chatReady: true,
					reviewNeedsBudget: false,
					budgetReached: false,
					unpricedUsage: false,
					reviewUnavailable: false,
					chatUnavailable: false,
					reviewModel: orbitCourse.models.review,
					budget: {
						spentUsd: reviewUsage.instanceTotalCostUsd,
						budgetUsd: reviewUsage.instanceMonthlyBudgetUsd,
					},
				},
			} satisfies WorkspaceOverview),
		),
	];
}

export function handlers(role: WorkspaceMembership["role"], instanceAdmin = false) {
	const canAdminister = role !== "MEMBER" || instanceAdmin;
	const owner = role === "OWNER";
	let eventRows = [...failedEvents];
	const orbit = workspaceLifecycle(ws, workspaceDetail, canAdminister);
	const seminar = workspaceLifecycle(seminarAddress, seminarDetail, canAdminister);
	let publicActivity: PublicActivityWorkspaceSettings = {
		enabled: false,
		allowSearchEngines: false,
		contributorsWithoutAccount: false,
	};
	const reply = (value: JsonBodyType) =>
		canAdminister ? HttpResponse.json(value) : HttpResponse.json(null, { status: 403 });
	return [
		...accountSettings(),
		...resourceHandlers(ws, orbitCourse, canAdminister),
		...resourceHandlers(seminarAddress, seminarCourse, canAdminister),
		http.get("http://api.test/api/workspaces", () =>
			orbit.changed() || seminar.changed()
				? HttpResponse.json([orbit.detail(), seminar.detail()])
				: undefined,
		),
		...orbit.handlers,
		...seminar.handlers,
		...seminarHandlers(reply, canAdminister, owner),
		http.get(harbourAddress, () =>
			reply({
				...harbourWorkspace,
				updatedAt: new Date(daysAgo(1)),
				practiceReviewEventEnabled: false,
				practiceReviewRequestEnabled: true,
				boardReviewsEnabled: false,
				publicActivityEnabled: false,
			} satisfies Workspace),
		),
		http.get(`${harbourAddress}/members/me`, () => HttpResponse.json(ownMembership(role))),
		http.get(`${harbourAddress}/connections`, () => reply([])),
		http.get(`${harbourAddress}/connections/catalog`, () =>
			reply([
				{
					kind: "OUTLINE",
					displayName: "Outline",
					credentialsStored: false,
					managedAtProvider: false,
					nextAction: "CONNECT",
				},
			] satisfies Wire<IntegrationCatalogEntry>[]),
		),
		http.get(`${harbourAddress}/failed-events`, () => reply({ content: [] })),
		http.get("*/admin/settings/public-activity", () =>
			instanceAdmin
				? HttpResponse.json({ allowed: true, etag: '"1"' } satisfies PublicActivityPolicy)
				: HttpResponse.json(null, { status: 403 }),
		),
		...outlineDisconnectHandlers(ws, integrations, connections, 3, canAdminister),
		http.get(`${ws}/connections/1`, () => reply(githubConnection)),
		...connectionSyncHandlers(ws, githubSync, canAdminister, recentJobs),
		...connectionSyncHandlers(ws, slackSync, canAdminister),
		...connectionSyncHandlers(ws, outlineSync, canAdminister),
		http.get(`${ws}/connections/1/sync/resources`, () => reply(resources)),
		http.get(`${ws}/connections/2/sync/resources`, () => reply(channelResources)),
		http.get(`${ws}/connections/3/sync/resources`, () => reply(outlineResources)),
		http.get(`${ws}/connections/:id/provider-resource-cleanup`, () => reply(emptyJobs)),
		http.get(`${ws}/notices`, () => reply(notices)),
		http.get(`${ws}/failed-events`, ({ request }) => {
			const provider = new URL(request.url).searchParams.get("provider");
			const content = eventRows.filter((event) => provider === null || event.provider === provider);
			return reply({ content });
		}),
		http.post(`${ws}/failed-events/:id/replays`, ({ params }) => {
			if (!canAdminister) {
				return failure(403, "Workspace administration is required");
			}
			const event = eventRows.find(({ id }) => id === Number(params.id));
			if (event === undefined) {
				return failure(404, "Failed event not found");
			}
			eventRows = eventRows.filter(({ id }) => id !== event.id);
			return HttpResponse.json({
				...event,
				replayedAt: NOW.toISOString(),
				replayedBy: instanceAdmin ? story.people.ines.id : story.people.theo.id,
			} satisfies Wire<FailedEvent>);
		}),
		http.get(`${ws}/repositories`, () => reply([...story.repositories])),
		http.get(`${ws}/slack/scopes`, () => reply({ missingScopes: [] } satisfies SlackScopes)),
		...slackChannelHandlers(canAdminister, instanceAdmin),
		http.get(`${ws}/slack/channels/candidates`, () => reply([])),
		...outlineCollectionHandlers(ws, outlineCollections, canAdminister),
		http.get(`${ws}/outline/collections/candidates`, () => reply([])),
		http.get(`${ws}/connections/outline/api-key`, () =>
			reply({ accepted: true, name: "Orbit reading key", lastActiveAt: outlineSyncedAt }),
		),
		http.get(`${ws}/activity/hidden-contributors`, () => reply([])),
		http.get(`${ws}/public-activity`, () => reply(publicActivity)),
		http.patch(`${ws}/public-activity`, async ({ request }) => {
			if (!canAdminister) {
				return failure(403, "Workspace administration is required");
			}
			const body = zUpdateWorkspacePublicActivityRequest.safeParse(await request.json());
			if (!body.success) {
				return failure(400, "The public activity settings are invalid");
			}
			const enabled = body.data.publicActivityEnabled ?? publicActivity.enabled;
			publicActivity = {
				enabled,
				allowSearchEngines:
					enabled && (body.data.allowSearchEngines ?? publicActivity.allowSearchEngines),
				contributorsWithoutAccount:
					enabled &&
					(body.data.contributorsWithoutAccount ?? publicActivity.contributorsWithoutAccount),
			};
			return HttpResponse.json(publicActivity);
		}),
		http.get(`${ws}/support-resources`, () => reply({} satisfies SupportResources)),
		http.get(`${ws}/llm/settings`, () =>
			reply({ ownProviderAllowed: true } satisfies WorkspaceLlmSettings),
		),
		...modelAssignmentHandlers(ws, canAdminister),
		http.get(`${ws}/llm/available-models`, () => reply(availableModels)),
		...providerHandlers(canAdminister),
		http.get(`${ws}/llm/models`, () => reply([])),
		http.get(`${ws}/llm/usage`, ({ request }) =>
			reply(usage(new URL(request.url).searchParams.get("month") ?? currentMonth)),
		),
		http.get(`${ws}/config-audit`, () =>
			reply({ content: [auditEntry] } satisfies Wire<CursorPageDtoConfigAuditEntryView>),
		),
		http.get(`${ws}/config-audit/count`, () => reply({ total: 1 })),
		http.get(`${ws}/config-audit/:id`, ({ params }) =>
			params.id === "1" ? reply(auditEntry) : HttpResponse.json(null, { status: 404 }),
		),
		...firstVisitHandlers(
			ws,
			orbitCourse.name,
			[
				{
					connectionId: 2,
					displayName: "Slack",
					providerType: "SLACK",
					teamName: orbitCourse.name,
					available: false,
					linked: false,
					required: false,
				} satisfies WorkspaceOnboardingLink,
				outlineOnboardingLink(3, orbitCourse.name),
			],
			canAdminister,
			owner,
		),
		...passkeyPolicyHandlers(ws, canAdminister),
		http.get(`${ws}/mcp-grants`, () => reply([])),
	];
}
