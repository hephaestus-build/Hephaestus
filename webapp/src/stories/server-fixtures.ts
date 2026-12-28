import {
	daysAgo,
	harbourCourse,
	NOW,
	orbitCourse,
	seminarCourse,
	story,
	studioCourse,
} from "#screenshot-story";
import type {
	AdminWorkspaceDetails,
	AdminWorkspaceHealth,
	AdminWorkspaceView,
	ConfigAuditEntryView,
	InstanceOverview,
	LlmUsageByDay,
	LlmUsageByJobType,
	ServerActivity,
	SilentMode,
} from "@/api/types.gen";
import { SMALLEST_COUNT } from "@/lib/small-counts";

export const courseMonth = NOW.toISOString().slice(0, 7);
const courses = [orbitCourse, harbourCourse, studioCourse, seminarCourse];

/** Price and run counts follow the course's completed reviews in the selected month. */
export function courseLedger(workspaceSlug: string, month: string) {
	const course = courses.find(({ slug }) => slug === workspaceSlug);
	const reviews = course?.reviews ?? [];
	const daily = new Map<string, { cents: number; events: number; unpriced: number }>();
	for (const review of reviews) {
		if (review.completedAt == null || !review.completedAt.startsWith(month)) {
			continue;
		}
		const cost = "costCents" in review ? review.costCents : undefined;
		if (cost === 0) {
			continue;
		}
		const day = review.completedAt.slice(0, 10);
		const row = daily.get(day) ?? { cents: 0, events: 0, unpriced: 0 };
		row.events += 1;
		if (cost === undefined) {
			row.unpriced += 1;
		} else {
			row.cents += cost;
		}
		daily.set(day, row);
	}
	const rows = [...daily.values()];
	const instanceTotalCostUsd = rows.reduce((total, row) => total + row.cents, 0) / 100;
	const unpricedEventCount = rows.reduce((total, row) => total + row.unpriced, 0);
	const events = rows.reduce((total, row) => total + row.events, 0);
	const byDay: LlmUsageByDay[] = [...daily.entries()]
		.sort(([left], [right]) => left.localeCompare(right))
		.map(([day, row]) => ({
			day: new Date(`${day}T00:00:00.000Z`),
			events: row.events,
			instanceTotalCostUsd: row.cents / 100,
			ownProviderTotalCostUsd: 0,
			unpricedEventCount: row.unpriced,
		}));
	const byJobType: LlmUsageByJobType[] =
		events === 0
			? []
			: [
					{
						jobType: "PRACTICE_REVIEW",
						events,
						instanceTotalCostUsd,
						ownProviderTotalCostUsd: 0,
						unpricedEventCount,
						inputTokens: events * 24_613,
						outputTokens: events * 1892,
						cacheReadTokens: events * 9782,
						cacheWriteTokens: events * 2161,
						totalCalls: events,
					},
				];
	return { instanceTotalCostUsd, unpricedEventCount, events, byDay, byJobType };
}

const orbitLedger = courseLedger(orbitCourse.slug, courseMonth);
const orbitId = 1;
const harbourId = 2;
const connectionRefusedAt = new Date(daysAgo(1));

const midnight = new Date(NOW);
midnight.setUTCHours(0, 0, 0, 0);
const dayMs = 86_400_000;
const activityCourses = [orbitCourse, studioCourse, seminarCourse];
const activityReviews = activityCourses.flatMap((course) => course.reviews);

function shownCount(count: number) {
	return count === 0 || count >= SMALLEST_COUNT ? count : null;
}

function activityWeek(offset: number) {
	return Array.from({ length: 7 }, (_, index) => {
		const from = new Date(midnight.getTime() - (offset + 7 - index) * dayMs);
		const date = from.toISOString().slice(0, 10);
		const reviews = activityReviews.filter(
			(review) =>
				review.completedAt?.startsWith(date) === true &&
				(review.status === "COMPLETE" || review.status === "PARTIAL"),
		);
		const deliveries = orbitCourse.feedback.filter(
			(entry) =>
				entry.deliveredAt?.startsWith(date) === true &&
				entry.state === "DELIVERED" &&
				entry.destination === "ON_WORK",
		);
		const recipients = new Set(
			deliveries.map(
				(entry) => orbitCourse.reviews.find((review) => review.id === entry.reviewId)?.person.id,
			),
		);
		return {
			from,
			incoming: shownCount(
				activityReviews.filter(
					(review) => review.origin === "EVENT" && review.createdAt.startsWith(date),
				).length,
			),
			reviews: shownCount(reviews.length),
			feedback:
				recipients.size < SMALLEST_COUNT && deliveries.length > 0
					? null
					: shownCount(deliveries.length),
			stoppedForBudget: 0,
		};
	});
}

const recentReviewTimes = activityReviews
	.flatMap((review) => {
		if (
			(review.status !== "COMPLETE" && review.status !== "PARTIAL") ||
			review.completedAt == null
		) {
			return [];
		}
		const finished = Date.parse(review.completedAt);
		return finished < midnight.getTime() && finished >= midnight.getTime() - 7 * dayMs
			? [(finished - Date.parse(review.createdAt)) / 1000]
			: [];
	})
	.sort((left, right) => left - right);
const middle = (recentReviewTimes.length - 1) / 2;

export const serverActivity: ServerActivity = {
	asOf: NOW,
	current: activityWeek(0),
	previous: activityWeek(7),
	connectionFaults: [
		{
			workspaceId: orbitId,
			workspaceName: orbitCourse.name,
			kind: "SLACK",
			cause: "CREDENTIAL_REFUSED",
			action: "RECONNECT",
			openedAt: connectionRefusedAt,
			closedAt: null,
		},
	],
	budgetStops: [],
	queue: {
		waiting: shownCount(activityReviews.filter((review) => review.status === "QUEUED").length),
		running: shownCount(activityReviews.filter((review) => review.status === "RUNNING").length),
		heldForBudget: 0,
		oldestWaitingSince: null,
	},
	timing: {
		samples: shownCount(recentReviewTimes.length),
		medianSeconds:
			recentReviewTimes.length >= SMALLEST_COUNT
				? ((recentReviewTimes[Math.floor(middle)] ?? 0) +
						(recentReviewTimes[Math.ceil(middle)] ?? 0)) /
					2
				: null,
		queueShare: null,
		preparationShare: null,
		executionShare: null,
	},
};

export const pilotWorkspaces: AdminWorkspaceView[] = Object.values(story.workspaces).map(
	(workspace, index) => {
		const hasOwner = [orbitCourse.slug, studioCourse.slug, seminarCourse.slug].some(
			(slug) => slug === workspace.slug,
		);
		const course = courses.find(({ slug }) => slug === workspace.slug);
		const people = course !== undefined && "people" in course ? course.people.length : undefined;
		const scm = workspace.slug === orbitCourse.slug || workspace.slug === harbourCourse.slug;
		return {
			id: index + 1,
			workspaceSlug: workspace.slug,
			displayName: workspace.name,
			status: "ACTIVE",
			accountLogin: workspace.slug,
			providerType: scm ? "GITHUB" : undefined,
			ownerLogin: hasOwner ? story.people.theo.name : undefined,
			hasOwner,
			memberCount: people !== undefined && people >= SMALLEST_COUNT ? people : undefined,
			createdAt: new Date(daysAgo(60)),
		};
	},
);

export const openServer: InstanceOverview = {
	checkedAt: NOW,
	release: {
		history: [],
		running: { channel: "RELEASE", environment: "production", roles: ["SERVER"], version: "1.0.0" },
		status: "CURRENT",
	},
	configuration: [
		{
			id: "auth.login-provider",
			requirement: "REQUIRED",
			status: "SATISFIED",
			subject: "Sign-in providers",
			explanation: "One sign-in provider is active.",
			roles: ["SERVER"],
			documentationUrl: "/admin/settings/sign-in",
		},
		{
			id: "email.outgoing",
			requirement: "OPTIONAL",
			status: "SATISFIED",
			subject: "Outgoing email",
			explanation: "The server has an address for outgoing email.",
			roles: ["SERVER"],
			documentationUrl: "/admin/settings#email",
		},
	],
	email: { configured: true, waitingForRetry: 0 },
	workspaceCount: Object.keys(story.workspaces).length,
	activeWorkspaces: Object.keys(story.workspaces).length,
	visibleMemberships: pilotWorkspaces.reduce((total, item) => total + (item.memberCount ?? 0), 0),
	membershipsWithheld: true,
	refusedWorkspaces: 0,
	refusedConnections: [],
	ownerlessWorkspaces: [],
	workspacesWithoutBudget: 0,
	installationsAwaitingApproval: 0,
	catalogUpdates: 0,
	feedbackToRetry: 0,
	feedbackToCleanUp: 0,
	models: {
		configured: new Set([orbitCourse.models.review, orbitCourse.models.chat]).size,
		refused: [],
		confirmedCostUsd: courses.reduce(
			(total, course) => total + courseLedger(course.slug, courseMonth).instanceTotalCostUsd,
			0,
		),
		costUnavailable: false,
	},
	recentActivity: [
		{
			id: 4,
			eventType: "LOGIN",
			result: "SUCCESS",
			occurredAt: new Date(NOW.getTime() - 12 * 60_000),
			accountId: story.people.ines.id,
			account: { id: story.people.ines.id, displayName: story.people.ines.name },
		},
		{
			id: 3,
			eventType: "LOGIN_FAILED",
			result: "FAILURE",
			occurredAt: new Date(NOW.getTime() - 24 * 60_000),
		},
	],
};

export const pilotServer: InstanceOverview = {
	...openServer,
	release: {
		status: "UPDATE_AVAILABLE",
		running: {
			channel: "RELEASE",
			environment: "production",
			roles: ["SERVER"],
			version: "1.0.0",
			commit: "a".repeat(40),
			image: `ghcr.io/hephaestus-build/server@sha256:${"b".repeat(64)}`,
		},
		runningSince: new Date(daysAgo(12)),
		lastAttempt: new Date(daysAgo(1)),
		lastSuccess: new Date(daysAgo(1)),
		nextCheck: new Date(NOW.getTime() + 60 * 60_000),
		latest: {
			version: "1.1.0",
			publishedAt: new Date(daysAgo(3)),
			notesUrl: "https://github.com/hephaestus-build/Hephaestus/releases/tag/v1.1.0",
			schemaMigrations: true,
		},
		history: [
			{
				id: 2,
				revision: 12,
				version: "1.0.0",
				environment: "production",
				channel: "RELEASE",
				startedAt: new Date(daysAgo(12)),
			},
			{
				id: 1,
				revision: 11,
				version: "0.9.4",
				environment: "production",
				channel: "RELEASE",
				startedAt: new Date(daysAgo(30)),
			},
		],
	},
	refusedWorkspaces: 1,
	refusedConnections: [
		{
			workspaceId: orbitId,
			workspaceName: orbitCourse.name,
			kind: "SLACK",
			since: connectionRefusedAt,
		},
	],
	ownerlessWorkspaces: pilotWorkspaces
		.filter((workspace) => !workspace.hasOwner)
		.map(({ id, displayName }) => ({ id, name: displayName })),
	workspacesWithoutBudget: 1,
	installationsAwaitingApproval: 1,
	catalogUpdates: 1,
	models:
		openServer.models == null
			? undefined
			: {
					...openServer.models,
					costUnavailable: courseLedger(harbourCourse.slug, courseMonth).unpricedEventCount > 0,
				},
};

const [orbit] = pilotWorkspaces;
if (orbit === undefined) {
	throw new Error("The scenario needs Orbit Labs.");
}

export const courseModel = { id: 21, name: orbitCourse.models.review };

export const orbitDetails: AdminWorkspaceDetails = {
	workspace: orbit,
	month: courseMonth,
	usage: {
		workspaceSlug: orbit.workspaceSlug,
		displayName: orbit.displayName,
		instanceMonthlyBudgetUsd: orbitCourse.models.sharedCapUsd,
		instanceBudgetChoice: "LIMIT",
		instanceTotalCostUsd: orbitLedger.instanceTotalCostUsd,
		instanceUnmeasured: { calls: 0, upperBoundUsd: 0 },
		instanceBudgetVerdict: "WITHIN",
		instancePaused: false,
		ownProviderBudgetChoice: "NOT_CHOSEN",
		ownProviderTotalCostUsd: 0,
		ownProviderUnmeasured: { calls: 0, upperBoundUsd: 0 },
		ownProviderBudgetVerdict: "WITHIN",
		ownProviderPaused: false,
		ownProviderInUse: false,
		events: orbitLedger.events,
	},
	sharedModels: [courseModel],
	integrations: [
		{ kind: "GITHUB", state: "ACTIVE", problems: [], refused: false },
		{ kind: "OUTLINE", state: "ACTIVE", problems: [], refused: false },
		{
			kind: "SLACK",
			state: "ACTIVE",
			problems: ["CREDENTIAL_REFUSED"],
			refused: true,
			refusedSince: connectionRefusedAt,
		},
	],
	lastSuccessfulSyncAt: new Date(NOW.getTime() - 3 * 60 * 60_000),
};

export const orbitAudit: ConfigAuditEntryView = {
	id: 1,
	elevatedViaInstanceAdmin: false,
	occurredAt: new Date(daysAgo(3)),
	action: "UPDATED",
	entityType: "WORKSPACE_INSTANCE_LLM_BUDGET",
	entityId: String(orbit.id),
	actorKind: "USER",
	actorAccountId: story.people.ines.id,
	actor: { id: story.people.ines.id, displayName: story.people.ines.name },
	workspaceId: orbit.id,
	changedKeys: ["monthlyBudgetUsd"],
	oldValue: JSON.stringify({ monthlyBudgetUsd: null, choice: "NO_LIMIT" }),
	newValue: JSON.stringify({ monthlyBudgetUsd: orbitCourse.models.sharedCapUsd, choice: "LIMIT" }),
};

export const serverHealth: AdminWorkspaceHealth = {
	refusedWorkspaceIds: [orbit.id],
	unchosenBudgetWorkspaceIds: [harbourId],
	workspaces: pilotWorkspaces.map(({ id, workspaceSlug }) => ({
		workspaceId: id,
		integrations: workspaceIntegrations(workspaceSlug),
		lastSuccessfulSyncAt: id === orbit.id ? orbitDetails.lastSuccessfulSyncAt : undefined,
	})),
};

export function workspaceIntegrations(
	workspaceSlug: string,
): AdminWorkspaceDetails["integrations"] {
	if (workspaceSlug === orbitCourse.slug) {
		return orbitDetails.integrations;
	}
	if (workspaceSlug === seminarCourse.slug) {
		return [{ kind: "OUTLINE", state: "ACTIVE", problems: [], refused: false }];
	}
	if (workspaceSlug === harbourCourse.slug) {
		return [{ kind: "GITHUB", state: "ACTIVE", problems: [], refused: false }];
	}
	return [];
}
export const silentModeOff: SilentMode = { engaged: false, etag: '"1"' };
