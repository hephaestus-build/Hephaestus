import { busyReviewQueue, reviewQueueHead } from "@/areas/reviews/admin/practice-reviews/fixtures";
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
export const snapshot: ReviewQueue = {
	...busyReviewQueue,
	asOf,
	head: [waiting],
	waiting: 1,
	running: 0,
	oldestWaitingSince: waiting.since,
	heldForBudget: 0,
	finishedLastHour: 1,
	profile: {
		arrived: 2,
		finished: 1,
		next: [waiting],
		groups: [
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
			active: [],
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
				{ name: "REVIEW", amount: 0, median: 420, p90: 1860, delayed: false },
				{ name: "FEEDBACK", amount: 0, median: 26, p90: 87, delayed: false },
			],
			pace: [0, 1, 1, 0, 0, 2].map((arrived, i) => ({
				start: ago((6 - i) * 3600),
				arrived,
				finished: i === 5 ? 1 : arrived,
				failed: 0,
				other: 0,
				open: i === 5 ? 1 : 0,
				timeouts: 0,
				failedTimeouts: 0,
			})),
		},
	},
};
