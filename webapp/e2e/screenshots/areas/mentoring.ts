import { http, HttpResponse } from "msw";

import type {
	FeedbackSettings,
	IntegrationCatalogEntry,
	MentoringDeliverySummary,
	MentoringPlan,
	MentoringPlanSummary,
	ModelAssignment,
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
import type { Wire } from "@/lib/dates";

import { daysAgo, NOW, story, WORKSPACE } from "#screenshot-story";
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
		updatedAt: daysAgo(1),
	},
];

export const comment: Wire<MentoringComment> = {
	id: "8448c76b-3ebd-46c1-8ea4-b5ebbe9709b1",
	reviewId: "1193d09f-e7ea-4a05-a3e0-e3b91cfb6290",
	item: { ...story.work.paging, id: "219" },
	feedbackId: "a1bdeaea-1c43-4653-9eb3-10a37b0be456",
	attemptedAt: daysAgo(8),
	state: "FAILED",
};
const postedComment: Wire<MentoringComment> = {
	id: "8448c76b-3ebd-46c1-8ea4-b5ebbe9709b2",
	reviewId: "1193d09f-e7ea-4a05-a3e0-e3b91cfb6291",
	item: { ...story.work.metrics, id: "223" },
	feedbackId: "a1bdeaea-1c43-4653-9eb3-10a37b0be457",
	attemptedAt: daysAgo(2),
	postedAt: daysAgo(2),
	state: "POSTED",
};

const publicRecords = [
	{
		...failedFeedbackDetail,
		id: comment.feedbackId,
		reviewId: comment.reviewId,
		item: comment.item,
		createdAt: comment.attemptedAt,
	},
	{
		...deliveredFeedbackDetail,
		id: postedComment.feedbackId,
		reviewId: postedComment.reviewId,
		item: postedComment.item,
		createdAt: postedComment.attemptedAt,
	},
];

export const summary: Wire<MentoringDeliverySummary> = {
	current: {
		from: daysAgo(7),
		to: NOW.toISOString(),
		stages: [
			{ stage: "PREPARED", pieces: 21 },
			{ stage: "SENT", pieces: 14 },
			{ stage: "WITHHELD", pieces: 7 },
		],
		withholdingReasons: [],
	},
	previous: {
		from: daysAgo(14),
		to: daysAgo(7),
		stages: [
			{ stage: "PREPARED", pieces: 17 },
			{ stage: "SENT", pieces: 12 },
			{ stage: "WITHHELD", pieces: 5 },
		],
		withholdingReasons: [],
	},
	openFailures: [
		{
			reason: "GITHUB/FAILED",
			description: "Comment delivery failed",
			count: 1,
			oldestFailure: daysAgo(8),
		},
	],
};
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
			if (!canReadDelivery) return new HttpResponse(null, { status: 403 });
			const failed = new URL(request.url).searchParams.get("failed") === "true";
			const content = failed ? [comment] : [comment, postedComment];
			return HttpResponse.json({
				content,
				page: 0,
				size: 25,
				totalElements: content.length,
				totalPages: 1,
			});
		}),
		http.get(reviews, ({ request }) => {
			if (!canReadDelivery) return new HttpResponse(null, { status: 403 });
			const states = new URL(request.url).searchParams
				.getAll("state")
				.flatMap((state) => state.split(","));
			const content = publicRecords.filter(
				(row) => states.length === 0 || states.includes(row.state),
			);
			return HttpResponse.json({
				content,
				page: 0,
				size: 25,
				totalElements: content.length,
				totalPages: 1,
			});
		}),
		http.get(`${reviews}/locations`, ({ request }) => {
			const state = new URL(request.url).searchParams.get("state");
			return HttpResponse.json(
				state === "DELIVERED" || state === "FAILED"
					? [{ reason: "GITHUB", description: "GitHub", count: 1 }]
					: [],
			);
		}),
		http.get(`${reviews}/reasons`, () => HttpResponse.json([])),
		http.get(`${base}/practices/reviews/overview`, () => HttpResponse.json(practiceReviewOverview)),
		http.get(`${base}/practices/reviews/tab-counts`, () =>
			HttpResponse.json({ reviews: 7, results: 14, problems: 5, feedback: publicRecords.length }),
		),
		http.get(`${reviews}/:feedbackId`, ({ params }) => {
			const index = publicRecords.findIndex((row) => row.id === params.feedbackId);
			const row = publicRecords[index];
			const copy = [comment, postedComment][index];
			if (!canReadDelivery) return new HttpResponse(null, { status: 403 });
			if (!row || !copy) return new HttpResponse(null, { status: 404 });
			return HttpResponse.json({
				...row,
				copies: row.copies.slice(0, 1).map((stored) => ({ ...stored, id: copy.id })),
			});
		}),
		http.get(`${base}/repositories`, () => HttpResponse.json(story.repositories)),
		http.get(`${base}/model-assignments`, () => HttpResponse.json(models)),
		http.get(`${base}/llm/usage`, ({ request }) =>
			HttpResponse.json(usageReport(new URL(request.url).searchParams.get("month") ?? "2026-10")),
		),
		http.get(`${base}/connections/catalog`, () => HttpResponse.json(integrations)),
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
