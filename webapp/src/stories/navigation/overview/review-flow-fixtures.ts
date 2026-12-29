import { busyReviewQueue, reviewQueueHead } from "@/areas/reviews/admin/practice-reviews/fixtures";
import { examples } from "@/stories/navigation/review-examples";
import { STORY_NOW } from "@/stories/story-clock";
import type { ReviewQueue, ReviewQueueItem } from "./records";

const morning = new Date(STORY_NOW);
morning.setUTCHours(9, 8, 0, 0);
export const asOf = morning;
export const ago = (seconds: number) => new Date(asOf.getTime() - seconds * 1000);
const waiting: ReviewQueueItem = {
	...reviewQueueHead.waitingShort,
	attempt: 1,
	delayReason: null,
	people: null,
	tokens: null,
	models: null,
	operation: "REVIEW",
	item: {
		id: "pr-42",
		label: "#42",
		kind: "scm.pull_request",
		provider: "GITHUB",
		title: "Retry failed imports",
	},
	since: ago(480),
};
const running = examples.map(({ item, seconds }): ReviewQueueItem => ({
	...waiting,
	item,
	status: "RUNNING",
	since: ago(seconds),
	jobId: item.id,
	reviewId: item.id,
}));
const open = running.length + 1;
export const snapshot: ReviewQueue = {
	...busyReviewQueue,
	asOf,
	head: [waiting, ...running],
	waiting: 1,
	running: running.length,
	oldestWaitingSince: waiting.since,
	heldForBudget: 0,
	finishedLastHour: 1,
	profile: {
		arrived: open + 1,
		finished: 1,
		next: [waiting],
		groups: [
			{
				state: "RUNNING",
				operation: "REVIEW",
				amount: running.length,
				fiveOrMore: 0,
				oneToFive: 1,
				underMinute: 1,
			},
			{
				state: "WAITING",
				operation: "REVIEW",
				amount: 1,
				fiveOrMore: 1,
				oneToFive: 0,
				underMinute: 0,
			},
		],
		flow: {
			verdict: "ACTIVE",
			holds: [],
			active: running.map((item) => ({ item, since: item.since, stage: "REVIEW" })),
			stages: [
				{
					name: "WAITING",
					amount: 1,
					median: 65,
					p90: 180,
					oldest: waiting.since,
					aboveUsual: 1,
					delayed: true,
				},
				{ name: "PREPARING", amount: 0, median: 41, p90: 95, delayed: false },
				{
					name: "REVIEW",
					amount: running.length,
					oldest: running[0]?.since,
					median: 420,
					p90: 1860,
					delayed: false,
				},
				{ name: "FEEDBACK", amount: 0, median: 26, p90: 87, delayed: false },
			],
			pace: [0, 1, 1, 0, 0, open + 1].map((arrived, i) => ({
				start: ago((6 - i) * 3600),
				arrived,
				finished: i === 5 ? 1 : arrived,
				failed: 0,
				other: 0,
				open: i === 5 ? open : 0,
				timeouts: 0,
				failedTimeouts: 0,
			})),
		},
	},
};
