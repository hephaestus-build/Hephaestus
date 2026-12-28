import { http, HttpResponse } from "msw";

import type {
	FeedbackSettings,
	IntegrationCatalogEntry,
	MentoringDeliverySummary,
	MentoringPlan,
	MentoringPlanSummary,
	ModelAssignment,
	OwnMentoringPlan,
	ReviewFeedback,
	WorkspaceMembership,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

import { daysAgo, NOW, story, WORKSPACE } from "../story";

const planId = "30fa2729-8217-4e16-9095-1e153e0755b9";
const planDocument = {
	name: story.plan.name,
	goal: story.goal,
	startsOn: "2026-10-19",
	endsOn: "2026-10-30",
	timeZone: "UTC",
	milestones: [{ key: "first-test-plan", name: story.plan.nextStep, date: story.plan.due }],
	moments: [],
};
export const ownPlan: Wire<OwnMentoringPlan> = {
	id: planId,
	plan: planDocument,
	inAudience: true,
	publishedVersion: 1,
	homeNew: false,
	youAreContact: false,
	contactName: story.people.theo.name,
	ownMilestones: [
		{
			milestone: "first-test-plan",
			planDate: story.plan.due,
			date: story.plan.due,
			daysLater: 0,
			status: "OPEN",
		},
	],
};
const plan: Wire<MentoringPlan> = {
	id: planId,
	draft: planDocument,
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

export const comment: Wire<ReviewFeedback> = {
	id: "8448c76b-3ebd-46c1-8ea4-b5ebbe9709b1",
	reviewId: "1193d09f-e7ea-4a05-a3e0-e3b91cfb6290",
	item: story.work.paging,
	bodyPreview: story.feedback.verify.headline,
	bodyTruncated: false,
	copyCounts: { planned: 0, writeStarted: 0, posted: 0, failed: 1, withheld: 0, retracted: 0 },
	createdAt: daysAgo(8),
	deliveredAt: null,
	destination: "ON_WORK",
	location: "GITHUB",
	person: null,
	replacesId: null,
	resultCount: 1,
	state: "FAILED",
	stopReason: null,
	textHidden: false,
	unverifiedHistory: false,
	withdrawn: false,
};
export const summary: Wire<MentoringDeliverySummary> = {
	from: daysAgo(7),
	to: NOW.toISOString(),
	openFailures: [{ reason: "DELIVERY_FAILED", description: "Comment delivery failed", count: 1 }],
	sent: 7,
	withheld: null,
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
	return [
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
		http.get(reviews, () =>
			canReadDelivery
				? HttpResponse.json({
						content: [comment],
						page: 0,
						size: 25,
						totalElements: 1,
						totalPages: 1,
					})
				: new HttpResponse(null, { status: 403 }),
		),
		http.get(`${base}/model-assignments`, () => HttpResponse.json(models)),
		http.get(`${base}/connections/catalog`, () => HttpResponse.json(integrations)),
		http.get(`${base}/admin/mentoring-plans`, () =>
			canReadDelivery ? HttpResponse.json(plans) : new HttpResponse(null, { status: 403 }),
		),
		http.get(`${base}/admin/mentoring-plans/${planId}`, () =>
			canReadDelivery ? HttpResponse.json(plan) : new HttpResponse(null, { status: 403 }),
		),
		http.get(`${base}/admin/mentoring-plans/${planId}/versions`, () => HttpResponse.json([])),
		http.get(`${base}/mentoring-plans/${planId}`, () => {
			if (instanceAdmin) {
				return new HttpResponse(null, { status: 404 });
			}
			return HttpResponse.json(
				canReadDelivery
					? { ...ownPlan, inAudience: false, youAreContact: true, ownMilestones: [] }
					: ownPlan,
			);
		}),
		http.get(`${base}/mentoring-plans`, () =>
			HttpResponse.json(
				instanceAdmin
					? []
					: canReadDelivery
						? [{ ...ownPlan, inAudience: false, youAreContact: true, ownMilestones: [] }]
						: [ownPlan],
			),
		),
	];
}
