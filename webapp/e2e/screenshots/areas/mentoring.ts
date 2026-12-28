import { http, HttpResponse } from "msw";

import type {
	FeedbackSettings,
	IntegrationCatalogEntry,
	MentoringDeliverySummary,
	MentoringFeedbackPeriod,
	ReviewFeedbackDetail,
	ReviewFeedbackCounts,
	ReviewResult,
	ReviewSummary,
	MentoringPlan,
	MentoringPlanSummary,
	ModelAssignment,
	OutlineCollection,
	PracticeDefinitionOptions,
	PracticeGroup,
	PracticeSettings,
	UpdatePracticeSettingsRequest,
	MentoringComment,
	WorkspaceMembership,
} from "@/api/types.gen";
import { usageReport } from "@/areas/ai-models/admin/usage/fixtures";
import { TIMELINES } from "@/areas/mentor/admin/plans/fixtures";
import {
	deliveredFeedbackDetail,
	failedFeedbackDetail,
	practiceReviewOverview,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import { toUtcDayParam } from "@/lib/date-range-search";
import type { Wire } from "@/lib/dates";
import { ITEM_KIND, itemKindLabel } from "@/lib/item-kinds";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { mockPracticeDefinitionOptions } from "@/mocks/fixtures/practice";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";

import {
	daysAgo,
	NOW,
	orbitCourse,
	orbitWorkspace,
	seminarCourse,
	story,
	studioCourse,
	WORKSPACE,
} from "#screenshot-story";
import { ownPlanFor, plan as ownPlan } from "./home";

const planId = ownPlan.id;
const plan: Wire<MentoringPlan> = {
	id: planId,
	draft: ownPlan.plan,
	audience: "NAMED_PEOPLE",
	people: [{ name: story.people.alex.name, accountId: String(story.people.alex.id) }],
	contact: { name: story.people.theo.name, accountId: String(story.people.theo.id) },
	status: "PUBLISHED",
	revision: 1,
	publishedVersion: 1,
	unpublishedChanges: false,
	problems: [],
};
const plans: Wire<MentoringPlanSummary>[] = [
	{
		id: planId,
		name: story.plan.name,
		status: "PUBLISHED",
		audience: "NAMED_PEOPLE",
		draftMilestones: plan.draft.milestones?.length ?? 0,
		draftStartsOn: plan.draft.startsOn,
		draftEndsOn: plan.draft.endsOn,
		updatedAt: daysAgo(1),
	},
];

const DAY_MS = 86_400_000;
const courseReviews = new Map(orbitCourse.reviews.map((review) => [review.id, review]));
const courseObservations = new Map(
	orbitCourse.observations.map((observation) => [observation.id, observation]),
);
const publicRecords = orbitCourse.feedback.flatMap((feedback) => {
	const { createdAt } = feedback;
	const review = courseReviews.get(feedback.reviewId);
	const observation = courseObservations.get(feedback.resultId);
	if (feedback.destination !== "ON_WORK" || review === undefined || observation === undefined) {
		return [];
	}
	const template = feedback.state === "DELIVERED" ? deliveredFeedbackDetail : failedFeedbackDetail;
	const item = { ...review.item, id: review.item.label.slice(1) };
	const failed = feedback.state === "FAILED" || feedback.state === "UNCONFIRMED";
	const hasCopy = failed || feedback.deliveredAt !== null;
	const row: Wire<ReviewFeedbackDetail> = {
		...template,
		...feedback,
		createdAt,
		item,
		person: {
			accountId: String(review.person.id),
			displayName: review.person.name,
			providerLogin: review.person.login,
			avatarUrl: null,
		},
		location: "GITHUB",
		bodyPreview: feedback.body,
		basis: template.basis.map((basis) => ({
			...basis,
			resultId: feedback.resultId,
			problemId: observation.problem?.id ?? null,
			result: {
				...basis.result,
				id: feedback.resultId,
				item: { ...item },
				capturedAt: createdAt,
				recordedAt: createdAt,
			},
		})),
		sends: [],
		decisions: [],
		checks: [],
		copies: hasCopy
			? template.copies.slice(0, 1).map((copy) => ({
					...copy,
					id: `a${feedback.id.slice(1)}`,
					body: feedback.body,
					externalUrl:
						feedback.deliveredAt === null || item.url === undefined
							? null
							: `${item.url}#issuecomment-${item.id}`,
					postedAt: feedback.deliveredAt,
					writeStartedAt: createdAt,
				}))
			: [],
	};
	return [{ row, feedback, review, observation }];
});

const publicComments = publicRecords.flatMap(({ row, feedback }) => {
	const [copy] = row.copies;
	if (copy === undefined) {
		return [];
	}
	let state: MentoringComment["state"] = "POSTED";
	if (feedback.state === "FAILED" || feedback.state === "UNCONFIRMED") {
		state = feedback.state;
	}
	return [
		{
			id: copy.id,
			reviewId: feedback.reviewId,
			feedbackId: feedback.id,
			item: row.item ?? undefined,
			attemptedAt: row.createdAt,
			postedAt: feedback.deliveredAt ?? undefined,
			state,
		},
	] satisfies Wire<MentoringComment>[];
});

const startOfDay = Date.parse(`${toUtcDayParam(NOW)}T00:00:00Z`);
const currentEnd = startOfDay - ((NOW.getUTCDay() + 6) % 7) * DAY_MS;
const currentStart = currentEnd - 7 * DAY_MS;
const previousStart = currentStart - 7 * DAY_MS;

type MentoringCourse = Pick<
	typeof orbitCourse | typeof studioCourse,
	"work" | "reviews" | "observations" | "feedback"
>;

function privatePeriod(
	from: number,
	to: number,
	course: MentoringCourse = orbitCourse,
): Wire<MentoringFeedbackPeriod> {
	const recipients = new Map(course.reviews.map((review) => [review.id, review.person.id]));
	const pieces = course.feedback.filter(
		(item) => item.destination !== "ON_WORK" && inPeriod(item.createdAt, from, to),
	);
	const distinct = (rows: typeof pieces) =>
		new Set(rows.map(({ reviewId }) => recipients.get(reviewId))).size;
	const stage = (
		name: "SENT" | "WITHHELD",
		reached: (item: (typeof pieces)[number]) => boolean,
	) => {
		const matches = pieces.filter(reached);
		const reachedPeople = new Set(matches.map(({ reviewId }) => recipients.get(reviewId)));
		const others = pieces.filter(({ reviewId }) => !reachedPeople.has(recipients.get(reviewId)));
		return {
			stage: name,
			pieces:
				pieces.length === 0 || (distinct(matches) >= 5 && distinct(others) >= 5)
					? matches.length
					: undefined,
		};
	};
	return {
		from: new Date(from).toISOString(),
		to: new Date(to).toISOString(),
		stages: [
			{
				stage: "PREPARED",
				pieces: pieces.length === 0 || distinct(pieces) >= 5 ? pieces.length : undefined,
			},
			stage("SENT", ({ deliveredAt }) => deliveredAt !== null && Date.parse(deliveredAt) < to),
			stage(
				"WITHHELD",
				({ deliveredAt, state }) =>
					deliveredAt === null && (state === "WITHHELD" || state === "FAILED"),
			),
		],
		withholdingReasons: [],
	};
}

function comparisonPeriod(): Wire<MentoringFeedbackPeriod> {
	return {
		from: new Date(previousStart).toISOString(),
		to: new Date(currentStart).toISOString(),
		stages: [],
		withholdingReasons: [],
	};
}

function inPeriod(date: string | null, from: number, to: number) {
	if (date === null) {
		return false;
	}
	const instant = Date.parse(date);
	return instant >= from && instant < to;
}

const failures = (state: Wire<MentoringComment>["state"]) =>
	publicComments.filter((comment) => comment.state === state);
const postedDates = new Map<string, number>();
for (const row of publicComments) {
	if (row.postedAt !== undefined) {
		const day = row.postedAt.slice(0, 10);
		postedDates.set(day, (postedDates.get(day) ?? 0) + 1);
	}
}

export const summary: Wire<MentoringDeliverySummary> = {
	current: privatePeriod(currentStart, currentEnd),
	previous: comparisonPeriod(),
	openFailures: (["FAILED", "UNCONFIRMED"] as const).flatMap((state) => {
		const comments = failures(state);
		const oldest = comments.at(-1)?.attemptedAt;
		return oldest === undefined
			? []
			: [
					{
						reason: `GITHUB/${state}`,
						description:
							state === "FAILED"
								? "Comment delivery failed on GitHub"
								: "Delivery is unconfirmed on GitHub",
						count: comments.length,
						oldestFailure: oldest,
					},
				];
	}),
	postedByDay: [...postedDates].map(([day, count]) => ({ day, count })),
	publicOutcomes: [...new Set(publicRecords.map(({ row }) => row.state))].map((state) => ({
		state,
		currentCount: publicRecords.filter(
			({ row }) => row.state === state && inPeriod(row.createdAt, currentStart, currentEnd),
		).length,
		previousCount: publicRecords.filter(
			({ row }) => row.state === state && inPeriod(row.createdAt, previousStart, currentStart),
		).length,
	})),
};

function filterRecords(url: URL) {
	const params = url.searchParams;
	const from = Date.parse(params.get("from") ?? daysAgo(70));
	const to = Date.parse(params.get("to") ?? NOW.toISOString());
	const states = params.getAll("state").flatMap((state) => state.split(","));
	const reasons = params.getAll("stopReason").flatMap((reason) => reason.split(","));
	const destinations = params
		.getAll("destination")
		.flatMap((destination) => destination.split(","));
	const group = params.get("groupSlug");
	const practice = params.get("practiceSlug");
	const reviewId = params.get("reviewId");
	const itemId = params.get("itemId");
	const itemKind = params.get("itemKind");
	const location = params.get("location");
	return publicRecords.filter(
		({ row, observation }) =>
			inPeriod(row.createdAt, from, to) &&
			(states.length === 0 || states.includes(row.state)) &&
			(reasons.length === 0 || (row.stopReason !== null && reasons.includes(row.stopReason))) &&
			(destinations.length === 0 || destinations.includes(row.destination)) &&
			(group === null || observation.practice.group.slug === group) &&
			(practice === null ||
				observation.practice.workspacePracticeSlug === practice ||
				observation.practice.slug === practice) &&
			(reviewId === null || row.reviewId === reviewId) &&
			(itemId === null || row.item?.id === itemId) &&
			(itemKind === null || row.item?.kind === itemKind) &&
			(location === null || row.location === location) &&
			(params.get("withdrawn") !== "true" || row.withdrawn) &&
			(params.get("partlyDelivered") !== "true" ||
				(row.state === "UNCONFIRMED" && row.deliveredAt !== null)),
	);
}

function pageOf<T>(rows: T[], url: URL) {
	const page = Number(url.searchParams.get("page") ?? 0);
	const size = Number(url.searchParams.get("size") ?? 25);
	return {
		content: rows.slice(page * size, (page + 1) * size),
		totalElements: rows.length,
		totalPages: Math.ceil(rows.length / size),
		page,
		size,
	};
}

const models: ModelAssignment[] = [
	{
		purpose: "CONVERSATION",
		dataHandlingTier: "CLOUD",
		enabled: true,
		ready: true,
		servedTiers: ["CLOUD"],
	},
];
const integrations: Wire<IntegrationCatalogEntry>[] = [
	{
		kind: "GITHUB",
		displayName: "GitHub",
		connectionState: "ACTIVE",
		credentialsStored: false,
		managedAtProvider: true,
		nextAction: "SYNC",
	},
	{
		kind: "SLACK",
		displayName: "Slack",
		connectionState: "ACTIVE",
		credentialsStored: true,
		managedAtProvider: false,
		nextAction: "RECONNECT",
		problem: { type: "CREDENTIAL_REFUSED", action: "RECONNECT", since: story.slackRefusedSince },
	},
];

function courseOverview(course: MentoringCourse, url: URL) {
	const from = Date.parse(url.searchParams.get("from") ?? daysAgo(60));
	const to = Date.parse(url.searchParams.get("to") ?? new Date(startOfDay + DAY_MS).toISOString());
	const buckets = Array.from({ length: Math.ceil((to - from) / DAY_MS) }, (_, index) => {
		const start = from + index * DAY_MS;
		const end = start + DAY_MS;
		return {
			start: new Date(start).toISOString(),
			reviews: course.reviews.filter((row) => inPeriod(row.createdAt, start, end)).length,
			results: course.observations.filter((row) => inPeriod(row.recordedAt, start, end)).length,
			feedback: course.feedback.filter(
				(row) => row.destination === "ON_WORK" && inPeriod(row.createdAt, start, end),
			).length,
		};
	});
	return { ...practiceReviewOverview, buckets };
}

function scopedReviewRows(course: MentoringCourse, url: URL) {
	const from = Date.parse(url.searchParams.get("from") ?? daysAgo(70));
	const to = Date.parse(url.searchParams.get("to") ?? NOW.toISOString());
	const reviewId = url.searchParams.get("reviewId");
	const resultId = url.searchParams.get("resultId");
	const itemId = url.searchParams.get("itemId");
	const kinds = url.searchParams.getAll("itemKind").flatMap((kind) => kind.split(","));
	const groups = url.searchParams.getAll("groupSlug").flatMap((group) => group.split(","));
	const practices = url.searchParams
		.getAll("practiceSlug")
		.flatMap((practice) => practice.split(","));
	const statuses = url.searchParams.getAll("status").flatMap((status) => status.split(","));
	const outcomes = url.searchParams.getAll("outcome").flatMap((outcome) => outcome.split(","));
	const byReview = Map.groupBy(course.observations, ({ reviewId: id }) => id);
	const reviews = course.reviews.filter(
		(row) =>
			(reviewId === null || row.id === reviewId) &&
			(itemId === null || row.item.label.slice(1) === itemId) &&
			(kinds.length === 0 || kinds.includes(row.item.kind)) &&
			((groups.length === 0 && practices.length === 0) ||
				(byReview.get(row.id) ?? []).some(
					({ practice }) =>
						(groups.length === 0 || groups.includes(practice.group.slug)) &&
						(practices.length === 0 ||
							practices.includes(practice.workspacePracticeSlug) ||
							practices.includes(practice.slug)),
				)),
	);
	const allowed = new Map(reviews.map((row) => [row.id, row]));
	const results = course.observations.filter(
		(row) =>
			allowed.has(row.reviewId) &&
			(resultId === null || row.id === resultId) &&
			inPeriod(row.recordedAt, from, to) &&
			(groups.length === 0 || groups.includes(row.practice.group.slug)) &&
			(practices.length === 0 ||
				practices.includes(row.practice.workspacePracticeSlug) ||
				practices.includes(row.practice.slug)) &&
			(outcomes.length === 0 || outcomes.includes(row.outcome)),
	);
	return {
		reviews: reviews.filter(
			(row) =>
				inPeriod(row.createdAt, from, to) &&
				(statuses.length === 0 || statuses.includes(row.status)),
		),
		results,
		allowed,
		byReview,
	};
}

function feedbackStates(rows: MentoringCourse["feedback"]): ReviewFeedbackCounts {
	const count = (state: string) => rows.filter((row) => row.state === state).length;
	return {
		ready: count("READY"),
		delivered: count("DELIVERED"),
		failed: count("FAILED"),
		withheld: count("WITHHELD"),
		rejected: count("REJECTED"),
		replaced: count("REPLACED"),
		unconfirmed: count("UNCONFIRMED"),
	};
}

function courseReviewLists(base: string, course: MentoringCourse, canRead: boolean) {
	const list = `${base}/practices/reviews`;
	return [
		http.get(list, ({ request }) => {
			const url = new URL(request.url);
			if (!canRead) {
				return new HttpResponse(null, { status: 403 });
			}
			const { reviews, byReview } = scopedReviewRows(course, url);
			const rows = reviews.map((row): Wire<ReviewSummary> => {
				const results = byReview.get(row.id) ?? [];
				const count = (outcome: string) =>
					results.filter((result) => result.outcome === outcome).length;
				return {
					activeJobCount: 0,
					audience: { kind: "OPERATIONAL", teamProjectId: null },
					batchId: null,
					change: null,
					completedAt: row.completedAt,
					contentState: "SHOWN",
					coverage: [],
					createdAt: row.createdAt,
					feedback: feedbackStates(course.feedback.filter(({ reviewId }) => reviewId === row.id)),
					feedbackAfterReview: null,
					id: row.id,
					item: row.item,
					itemVersion: null,
					jobCount: 1,
					kind: "ITEM",
					model: "GPT-4o mini",
					orderedAt: row.createdAt,
					origin: "EVENT",
					practices: [],
					progress: null,
					results: {
						met: count("MET"),
						notMet: count("NOT_MET"),
						couldNotDetermine: count("COULD_NOT_DETERMINE"),
						doesNotApply: count("DOES_NOT_APPLY"),
					},
					reviewedVersion: null,
					sealedAt: results.length === 0 ? null : row.completedAt,
					setup: null,
					startedBy: null,
					status: row.status,
					stopReason: null,
					versionKind: "ITEM_REVISION",
				};
			});
			return HttpResponse.json(
				pageOf(url.searchParams.get("sort") === "OLDEST" ? rows.toReversed() : rows, url),
			);
		}),
		http.get(`${list}/results`, ({ request }) => {
			const url = new URL(request.url);
			if (!canRead) {
				return new HttpResponse(null, { status: 403 });
			}
			const { results, allowed } = scopedReviewRows(course, url);
			const rows = results.flatMap((row): Wire<ReviewResult>[] => {
				const review = allowed.get(row.reviewId);
				if (review === undefined) {
					return [];
				}
				return [
					{
						acceptedAt: null,
						anchors: [],
						capturedAt: review.createdAt,
						currentness: "CURRENT",
						feedback: feedbackStates(course.feedback.filter(({ resultId }) => resultId === row.id)),
						id: row.id,
						item: review.item,
						markedIncorrectAt: row.markedIncorrectAt,
						notRead: null,
						origin: "EVENT",
						outcome: row.outcome,
						practiceName: row.practice.name,
						practiceSlug: row.practice.workspacePracticeSlug,
						problemCount: row.problem === null ? 0 : 1,
						problems: row.problem === null ? [] : [{ ...row.problem, severity: "MINOR" }],
						recordedAt: row.recordedAt,
						reviewId: row.reviewId,
						severity: row.problem === null ? null : "MINOR",
						summary: row.problem?.summary ?? null,
						unverifiableReason: null,
						withheld: false,
					},
				];
			});
			return HttpResponse.json(
				pageOf(url.searchParams.get("sort") === "OLDEST" ? rows.toReversed() : rows, url),
			);
		}),
	];
}

function definitionOptions(course: MentoringCourse): PracticeDefinitionOptions {
	const workKinds = new Map(course.work.map(({ item }) => [item.kind, item.provider]));
	return {
		sourceContract: mockPracticeDefinitionOptions.sourceContract,
		itemTypes: [...workKinds].map(([kind, provider]) => {
			const registered = mockPracticeDefinitionOptions.itemTypes.find((type) => type.kind === kind);
			return {
				kind,
				label: itemKindLabel(kind),
				aboutRoles: [],
				applicabilityClauses: [],
				applicabilitySources: [],
				readSources: [],
				reviewOnStateDimensions: [],
				scanItemKinds: [],
				scanSupported: false,
				feedbackOnWork: false,
				...registered,
				events: [
					{
						name: `${kind}.changed`,
						label: "Changed",
						recommended: true,
						connected: true,
						raisedBy: provider == null ? [] : [provider],
					},
				],
			};
		}),
	};
}

function courseWorkspace(course: typeof studioCourse) {
	const seminar = course.slug === seminarCourse.slug;
	return workspaceListItem(course.slug, {
		id: seminar ? 2 : 3,
		displayName: course.name,
		accountLogin: seminar ? "thesis-seminar" : "studio-course",
		practicesEnabled: true,
		providerType: undefined,
	});
}

function anotherCourse(course: typeof studioCourse, role: WorkspaceMembership["role"]) {
	const base = `*/workspaces/${course.slug}`;
	const sending: FeedbackSettings = { deliveryStatus: "ACTIVE", etag: '"1"' };
	const settings: PracticeSettings = {
		defaultFeedbackMode: "AUTOMATIC",
		defaultFeedbackModeOverride: null,
		workCopyEnabled: false,
		etag: '"1"',
	};
	const workspace = courseWorkspace(course);
	return [
		http.get(base, () => HttpResponse.json(workspace)),
		...courseReviewLists(base, course, true),
		http.get(`${base}/members/me`, () =>
			HttpResponse.json(
				ownMembership(role, {
					account: {
						id: String(story.people.theo.id),
						status: "ACTIVE",
						displayName: story.people.theo.name,
						identities: [],
					},
				}),
			),
		),
		http.get(`${base}/practice-settings`, () => HttpResponse.json(settings)),
		http.get(`${base}/feedback-settings`, () => HttpResponse.json(sending)),
		http.get(`${base}/practices`, () => HttpResponse.json([])),
		http.get(`${base}/onboarding/me`, () => HttpResponse.json(workspaceOnboarding(course.name))),
		http.get(`${base}/practice-groups`, () =>
			HttpResponse.json(
				course.groups.map(
					(group, position) =>
						({
							...group,
							id: group.slug,
							position,
							createdAt: daysAgo(90),
							updatedAt: null,
							description: null,
							icon: null,
							shownToPeople: true,
							catalogOrigin: {
								state: "YOURS",
								catalogSlug: null,
								localEdits: [],
								offeredDigest: null,
							},
							etag: '"1"',
						}) satisfies Wire<PracticeGroup>,
				),
			),
		),
		http.get(`${base}/practices/reviews/feedback`, ({ request }) =>
			HttpResponse.json(pageOf([], new URL(request.url))),
		),
		http.get(`${base}/practices/reviews/feedback/locations`, () => HttpResponse.json([])),
		http.get(`${base}/practices/reviews/feedback/reasons`, () => HttpResponse.json([])),
		http.get(`${base}/practices/reviews/tab-counts`, ({ request }) => {
			const { reviews, results } = scopedReviewRows(course, new URL(request.url));
			return HttpResponse.json({
				reviews: reviews.length,
				results: results.length,
				problems: results.filter(({ problem }) => problem !== null).length,
				feedback: 0,
			});
		}),

		http.get(`${base}/practices/definition-options`, () =>
			HttpResponse.json(definitionOptions(course)),
		),
		http.get(`${base}/overview`, () =>
			HttpResponse.json({
				checkedAt: NOW.toISOString(),
				integrations: { connected: [], faults: [] },
			}),
		),
		http.get(`${base}/overview/attention`, () => HttpResponse.json([])),
		http.get(`${base}/practices/reviews/overview`, ({ request }) =>
			HttpResponse.json(courseOverview(course, new URL(request.url))),
		),
		http.get(`${base}/practices/reviews/feedback/delivery-summary`, () =>
			HttpResponse.json({
				current: privatePeriod(currentStart, currentEnd, course),
				previous: comparisonPeriod(),
				openFailures: [],
				postedByDay: [],
				publicOutcomes: [],
			} satisfies Wire<MentoringDeliverySummary>),
		),
		http.get(`${base}/practices/reviews/feedback/comments`, ({ request }) =>
			HttpResponse.json(pageOf([], new URL(request.url))),
		),
		http.get(`${base}/admin/mentoring-plans`, () => HttpResponse.json([])),
		http.get(`${base}/mentoring-plans`, () => HttpResponse.json([])),
		http.get(`${base}/llm/usage`, ({ request }) => {
			const month = new URL(request.url).searchParams.get("month") ?? "2026-10";
			return HttpResponse.json({
				...usageReport(month),
				instanceTotalCostUsd: 0,
				byDay: [],
				byJobType: [],
			});
		}),
		http.get(`${base}/outline/collections`, () => HttpResponse.json(outlineCollections(course))),
	];
}

function outlineCollections(course: typeof studioCourse): Wire<OutlineCollection>[] {
	const sizes = new Map<string, number>();
	for (const { item } of course.work) {
		if (item.kind === ITEM_KIND.document && item.container !== undefined) {
			sizes.set(item.container, (sizes.get(item.container) ?? 0) + 1);
		}
	}
	return [...sizes].map(([name, count], index) => {
		const collectionId = `10000000-0000-4000-8000-${String(index + 1).padStart(12, "0")}`;
		return {
			id: collectionId,
			collectionId,
			name,
			documentCount: count,
			documentsUpstream: count,
			exportsSkippedForBudget: 0,
			color: null,
			icon: null,
			description: null,
			lastSyncError: null,
			lastSyncedAt: NOW.toISOString(),
			createdAt: daysAgo(90),
			state: "ENABLED",
			syncStatus: "COMPLETE",
			urlId: null,
		};
	});
}

export function handlers(role: WorkspaceMembership["role"], instanceAdmin = false) {
	const canReadDelivery = role === "ADMIN" || role === "OWNER";
	const base = `*/workspaces/${WORKSPACE}`;
	const reviews = `${base}/practices/reviews/feedback`;
	let sending: FeedbackSettings = { deliveryStatus: "ACTIVE", etag: '"1"' };
	let settings: PracticeSettings = {
		defaultFeedbackMode: "AUTOMATIC",
		defaultFeedbackModeOverride: "AUTOMATIC",
		workCopyEnabled: true,
		etag: '"1"',
	};
	return [
		...courseReviewLists(base, orbitCourse, canReadDelivery),
		...(canReadDelivery
			? [
					http.get("*/api/workspaces", () =>
						HttpResponse.json([
							orbitWorkspace,
							courseWorkspace(studioCourse),
							courseWorkspace(seminarCourse),
						]),
					),
					...anotherCourse(studioCourse, role),
					...anotherCourse(seminarCourse, role),
				]
			: []),
		http.get(`${base}/practices/definition-options`, () =>
			HttpResponse.json(definitionOptions(orbitCourse)),
		),
		http.get(`${base}/practice-settings`, () => HttpResponse.json(settings)),
		http.patch<never, UpdatePracticeSettingsRequest>(
			`${base}/practice-settings`,
			async ({ request }) => {
				const { defaultFeedbackMode, workCopyEnabled, reset } = await request.json();
				settings =
					reset?.includes("DEFAULT_FEEDBACK_MODE") === true
						? {
								defaultFeedbackMode: "AUTOMATIC",
								defaultFeedbackModeOverride: null,
								workCopyEnabled: false,
								etag: '"2"',
							}
						: {
								...settings,
								defaultFeedbackMode: defaultFeedbackMode ?? settings.defaultFeedbackMode,
								defaultFeedbackModeOverride:
									defaultFeedbackMode ?? settings.defaultFeedbackModeOverride,
								workCopyEnabled: workCopyEnabled ?? settings.workCopyEnabled,
								etag: '"2"',
							};
				return HttpResponse.json(settings);
			},
		),
		http.get(`${base}/feedback-settings`, () => HttpResponse.json(sending)),
		http.patch<never, Pick<FeedbackSettings, "deliveryStatus">>(
			`${base}/feedback-settings`,
			async ({ request }) => {
				sending = { ...(await request.json()), etag: '"2"' };
				return HttpResponse.json(sending);
			},
		),
		http.get(`${reviews}/delivery-summary`, () =>
			canReadDelivery ? HttpResponse.json(summary) : new HttpResponse(null, { status: 403 }),
		),
		http.get(`${reviews}/comments`, ({ request }) => {
			if (!canReadDelivery) {
				return new HttpResponse(null, { status: 403 });
			}
			const url = new URL(request.url);
			const failed = url.searchParams.get("failed") === "true";
			const reason = url.searchParams.get("reason");
			const from = url.searchParams.get("postedFrom") ?? "";
			const to = url.searchParams.get("postedTo") ?? "9999";
			const comments = publicComments.filter(
				(row) =>
					(!failed || row.state === "FAILED" || row.state === "UNCONFIRMED") &&
					(reason === null || reason === `GITHUB/${row.state}`) &&
					((from === "" && to === "9999") ||
						(row.postedAt !== undefined &&
							row.postedAt.slice(0, 10) >= from &&
							row.postedAt.slice(0, 10) <= to)),
			);
			return HttpResponse.json(pageOf(comments, url));
		}),
		http.get(reviews, ({ request }) => {
			if (!canReadDelivery) {
				return new HttpResponse(null, { status: 403 });
			}
			const url = new URL(request.url);
			const rows = filterRecords(url).map(({ row }) => row);
			if (url.searchParams.get("sort") === "OLDEST") {
				rows.reverse();
			}
			return HttpResponse.json(pageOf(rows, url));
		}),
		http.get(`${reviews}/locations`, ({ request }) => {
			const rows = filterRecords(new URL(request.url));
			return HttpResponse.json(
				rows.length === 0 ? [] : [{ reason: "GITHUB", description: "GitHub", count: rows.length }],
			);
		}),
		http.get(`${reviews}/reasons`, ({ request }) => {
			const counts = new Map<string, number>();
			for (const { row } of filterRecords(new URL(request.url))) {
				if (row.stopReason !== null) {
					counts.set(row.stopReason, (counts.get(row.stopReason) ?? 0) + 1);
				}
			}
			return HttpResponse.json(
				[...counts].map(([reason, count]) => ({ reason, description: reason, count })),
			);
		}),
		http.get(`${base}/practices/reviews/overview`, ({ request }) =>
			HttpResponse.json(courseOverview(orbitCourse, new URL(request.url))),
		),
		http.get(`${base}/practices/reviews/tab-counts`, ({ request }) => {
			const url = new URL(request.url);
			const { reviews: matchedReviews, results } = scopedReviewRows(orbitCourse, url);
			return HttpResponse.json({
				reviews: matchedReviews.length,
				results: results.length,
				problems: results.filter(({ problem }) => problem !== null).length,
				feedback: filterRecords(url).length,
			});
		}),
		http.get(`${reviews}/:feedbackId`, ({ params }) => {
			const match = publicRecords.find(({ row }) => row.id === params.feedbackId);
			if (!canReadDelivery) {
				return new HttpResponse(null, { status: 403 });
			}
			return match === undefined
				? new HttpResponse(null, { status: 404 })
				: HttpResponse.json(match.row);
		}),
		http.get(`${base}/repositories`, () => HttpResponse.json(story.repositories)),
		http.get(`${base}/overview`, () =>
			HttpResponse.json({
				checkedAt: NOW.toISOString(),
				integrations: {
					connected: ["GITHUB", "SLACK"],
					faults: [
						{
							tool: "SLACK",
							cause: "CREDENTIAL_REFUSED",
							action: "RECONNECT",
							openedAt: story.slackRefusedSince,
						},
					],
				},
			}),
		),
		http.get(`${base}/model-assignments`, () => HttpResponse.json(models)),
		http.get(`${base}/llm/usage`, ({ request }) =>
			HttpResponse.json(
				mentoringUsage(new URL(request.url).searchParams.get("month") ?? "2026-10"),
			),
		),
		http.get(`${base}/connections/catalog`, () => HttpResponse.json(integrations)),
		http.get(`${base}/members`, ({ request }) => {
			const url = new URL(request.url);
			// The plan picker reads the directory in pages of 100.
			if (url.searchParams.get("size") !== "100") {
				return;
			}
			const people = orbitCourse.people.map((person) =>
				ownMembership(person.id === story.people.theo.id ? "OWNER" : "MEMBER", {
					account: {
						id: String(person.id),
						status: "ACTIVE",
						displayName: person.name,
						identities: [{ provider: "GITHUB", login: person.login, displayName: person.name }],
					},
				}),
			);
			return canReadDelivery
				? HttpResponse.json(pageOf(people, url))
				: new HttpResponse(null, { status: 403 });
		}),
		http.get(`${base}/admin/mentoring-plans`, () =>
			canReadDelivery ? HttpResponse.json(plans) : new HttpResponse(null, { status: 403 }),
		),
		http.get(`${base}/admin/mentoring-plans/${planId}`, () =>
			canReadDelivery ? HttpResponse.json(plan) : new HttpResponse(null, { status: 403 }),
		),
		http.get(`${base}/admin/mentoring-plans/${planId}/preview`, () =>
			HttpResponse.json({ revision: plan.revision, problems: [], timelines: TIMELINES }),
		),
		http.get(`${base}/admin/mentoring-plans/${planId}/versions`, () => HttpResponse.json([])),
		http.get(`${base}/mentoring-plans`, () =>
			HttpResponse.json(instanceAdmin ? [] : [ownPlanFor(role)]),
		),
	];
}

function mentoringUsage(month: string) {
	const report = usageReport(month);
	if (month !== "2026-09") {
		return report;
	}
	return {
		...report,
		instanceTotalCostUsd: 12.04,
		byJobType: report.byJobType.map((row) =>
			row.jobType === "CONVERSATION_TURN"
				? { ...row, instanceTotalCostUsd: 2.4, totalCalls: 80, events: 40 }
				: row,
		),
		byDay: report.byDay.map((row, index) =>
			index === 3 ? { ...row, instanceTotalCostUsd: 4.19, events: 42 } : row,
		),
	};
}
