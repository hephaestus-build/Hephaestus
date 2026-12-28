import { HttpResponse, http } from "msw";

import type {
	CursorPageDtoMyReview,
	FollowedItemTrace,
	ItemTrace,
	ProfileReview,
	ResultList,
	ReviewRef,
	WorkPage,
	WorkspaceMembership,
} from "@/api/types.gen";
import { reviewDetailCompleted } from "@/areas/reviews/admin/practice-reviews/fixtures";
import type { Wire } from "@/lib/dates";
import { WORKSPACE, minutesAgo, story } from "@/../e2e/screenshots/story";

export const paging = { ...story.work.paging, id: "219" };
export const reviewId = "70b7d04a-60a7-4e07-9a9f-d84ee6406289";
const resultId = "ae45ae15-ef61-4c85-bc36-4cee44bdc09a";
const { practice } = story.feedback.verify;
const review = {
	kind: "ITEM",
	origin: "EVENT",
	status: "COMPLETE",
	id: reviewId,
	item: paging,
	createdAt: minutesAgo(90).toISOString(),
	completedAt: minutesAgo(88).toISOString(),
} satisfies Wire<ReviewRef>;
const result = {
	currentness: "CURRENT",
	origin: "EVENT",
	outcome: "NOT_MET",
	id: resultId,
	item: paging,
	reviewId,
	recordedAt: minutesAgo(88).toISOString(),
	practiceName: practice.name,
	practiceSlug: practice.slug,
	summary: story.feedback.verify.headline,
	problems: [],
} satisfies Wire<ResultList>;
const own: Wire<FollowedItemTrace> = {
	item: paging,
	review,
	events: [],
	results: [result],
	live: {
		status: "COMPLETE",
		stopping: false,
		practices: [{ name: practice.name, slug: practice.slug, status: "DONE" }],
	},
};
const profile: Wire<ProfileReview> = {
	review,
	results: [result],
	feedback: [
		{
			id: "4b5c3a97-20ef-43f5-b2fd-b57b2fe37e89",
			destination: "ON_WORK",
			deliveredAt: minutesAgo(87).toISOString(),
			state: "DELIVERED",
			copies: [],
		},
	],
	positionOnWork: 1,
	totalOnWork: 1,
};
const staff = {
	...reviewDetailCompleted,
	...review,
	feedbackAfterReview: null,
	item: paging,
	audience: { kind: "PERSONAL", teamProjectId: null },
	results: null,
	runtime: null,
	usage: null,
	practices: [
		{
			...reviewDetailCompleted.practices[0],
			practiceName: practice.name,
			practiceSlug: practice.slug,
			results: null,
		},
	],
};

const unknown = () => HttpResponse.json({ status: 404 }, { status: 404 });

export function handlers(role: WorkspaceMembership["role"], instanceAdmin = false) {
	const member = role === "MEMBER" && !instanceAdmin;
	const admin = role !== "MEMBER" || instanceAdmin;
	const prefix = `*/workspaces/${WORKSPACE}`;
	return [
		http.get(`${prefix}/my-reviews`, () =>
			HttpResponse.json({
				content: member
					? [
							{
								reviewId,
								itemId: paging.id,
								label: story.work.paging.title ?? "#219",
								status: "COMPLETE",
								createdAt: review.createdAt,
							},
						]
					: [],
			} satisfies Wire<CursorPageDtoMyReview>),
		),
		http.get(`${prefix}/my-reviews/${reviewId}`, () =>
			member ? HttpResponse.json(own) : unknown(),
		),
		http.get(`${prefix}/practices/items/${paging.id}`, () =>
			HttpResponse.json({
				item: paging,
				reviews: {
					content: member ? [profile] : [],
					page: 0,
					size: 20,
					totalPages: member ? 1 : 0,
					totalElements: member ? 1 : 0,
				},
			} satisfies Wire<WorkPage>),
		),
		http.get(`${prefix}/practices/items/${paging.id}/trace`, () =>
			admin
				? HttpResponse.json({
						item: paging,
						reviews: [review],
						events: [],
						practices: [],
					} satisfies Wire<ItemTrace>)
				: unknown(),
		),
		http.get(`${prefix}/practices/reviews/${reviewId}`, () =>
			admin ? HttpResponse.json(staff) : unknown(),
		),
	];
}
