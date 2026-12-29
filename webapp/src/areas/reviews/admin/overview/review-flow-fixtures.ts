import type { ReviewPaceVerdict } from "@/api/types.gen";
import { busyReviewQueue, reviewQueueHead } from "@/areas/reviews/admin/practice-reviews/fixtures";

const now = busyReviewQueue.asOf.getTime();
const ago = (seconds: number) => new Date(now - seconds * 1000);
const names = [
	"Simplify upload retries",
	"Fix sign-in redirect",
	"Improve search ranking",
	"Allow larger invoices",
	"Document the release",
];
function scene(
	verdict: ReviewPaceVerdict,
	waiting: number,
	oldest: number,
	running: number,
	arrivals: number[],
	finishes: number[],
	options: {
		feedback?: boolean;
		delayed?: boolean;
		first?: boolean;
		model?: boolean;
		timeouts?: boolean;
		drain?: number;
		growth?: number;
	} = {},
) {
	const preparing = Number(running > 3);
	const composing = Number(running > 6 || options.feedback === true);
	const open = waiting + running;
	let remaining = open;
	const pace = arrivals.map((arrived, i) => ({
		start: ago((6 - i) * 3600),
		arrived,
		finished: finishes[i] ?? 0,
		failed: options.timeouts === true ? Math.min(arrived, 4) : 0,
		other: 0,
		timeouts: options.timeouts === true ? Math.min(arrived, 3) : 0,
		failedTimeouts: options.timeouts === true ? Math.min(arrived, 3) : 0,
		open: 0,
	}));
	for (const point of [...pace].reverse()) {
		point.open = remaining;
		remaining += point.finished + point.failed + point.other - point.arrived;
	}
	const holds =
		options.model === true
			? [
					{
						reason: "MODEL",
						amount: 7635,
						hourly: [14, 18, 9, 24, 31, 36],
						oldest: ago(5 * 86_400),
					},
				]
			: [];
	const stages = [
		{
			name: "WAITING",
			delayed: options.delayed === true,
			amount: waiting,
			median: 65,
			p90: 180,
			aboveUsual: oldest > 180 ? Math.max(1, Math.floor(waiting * 0.94)) : 0,
			oldest: waiting ? ago(oldest) : undefined,
		},
		{
			name: "PREPARING",
			delayed: false,
			amount: preparing,
			oldest: preparing ? ago(37) : undefined,
			median: 41,
			p90: 95,
		},
		{
			name: "REVIEW",
			delayed: false,
			amount: running - preparing - composing,
			oldest: running ? ago(options.timeouts === true ? 2250 : 336) : undefined,
			median: 420,
			p90: 1860,
			aboveUsual: options.timeouts === true ? 1 : 0,
		},
		{
			name: "FEEDBACK",
			delayed: false,
			amount: composing,
			oldest: composing ? ago(27) : undefined,
			median: 26,
			p90: 87,
		},
	];
	const active = names.slice(0, running).map((title, i) => {
		const source = i % 2 === 0 ? reviewQueueHead.runningLong : reviewQueueHead.runningShort;
		let stage = "REVIEW";
		if (i === 1 && preparing) {
			stage = "PREPARING";
		}
		if (i === 1 + preparing && composing) {
			stage = "FEEDBACK";
		}
		const durations = [options.timeouts === true ? 2250 : 336, 258, 126, 112, 78];
		let seconds = durations[i] ?? 0;
		if (stage === "PREPARING") {
			seconds = 37;
		}
		if (stage === "FEEDBACK") {
			seconds = 27;
		}
		return {
			stage,
			since: ago(seconds),
			item: {
				...source,
				operation: stage === "FEEDBACK" ? ("MENTORING" as const) : ("REVIEW" as const),
				reviewId: source.reviewId.slice(0, -2) + (10 + i),
				jobId: source.jobId.slice(0, -2) + (10 + i),
				item: { ...source.item, title, label: `#${610 + i}` },
				attempt: options.timeouts === true && i === 0 ? 4 : 1,
				since: ago(seconds),
			},
		};
	});
	const stalled = verdict === "STALLED" || options.timeouts === true;
	const aged = oldest >= 300 ? Math.max(1, Math.floor(waiting * 0.9)) : 0;
	const queued = [
		reviewQueueHead.waitingShort,
		reviewQueueHead.waitingNew,
		...["Export invoices", "Keep search filters", "Retry failed imports"].map((title, i) => ({
			...reviewQueueHead.waitingLong,
			item: { ...reviewQueueHead.waitingLong.item, title, label: `#${1430 - i}` },
			jobId: reviewQueueHead.waitingLong.jobId.slice(0, -1) + (6 + i),
			reviewId: reviewQueueHead.waitingLong.reviewId.slice(0, -1) + (6 + i),
		})),
	]
		.slice(0, waiting)
		.map((item, i) => ({ ...item, since: ago(Math.round(oldest * (1 - i / 10))) }));
	const next =
		waiting === 1 ? queued : [{ ...reviewQueueHead.waitingLong, since: ago(Math.min(oldest, 60)) }];
	return {
		...busyReviewQueue,
		waiting,
		oldestWaitingSince: waiting ? ago(oldest) : null,
		running,
		heldForBudget: 0,
		finishedLastHour: finishes.at(-1) ?? 0,
		head: [...queued, ...active.map((row) => row.item)]
			.sort((a, b) => a.since.getTime() - b.since.getTime())
			.slice(0, 5),
		profile: {
			arrived: arrivals.at(-1) ?? 0,
			finished: finishes.at(-1) ?? 0,
			next: waiting > 0 && !stalled ? next : [],
			groups:
				waiting > 0
					? [
							{
								state: "WAITING" as const,
								operation: "REVIEW" as const,
								amount: waiting,
								fiveOrMore: aged,
								oneToFive: waiting - aged,
								underMinute: 0,
							},
						]
					: [],
			flow: {
				verdict,
				pace,
				stages:
					options.first === true
						? stages.map(({ name, amount, oldest: since }) => ({
								name,
								amount,
								oldest: since,
								delayed: false,
							}))
						: stages,
				holds,
				active,

				growingSince: options.growth == null ? undefined : ago(options.growth),
				drainSeconds: options.drain,
			},
		},
	};
}
const quiet = [0, 0, 0, 0, 0, 0];
export const loads = {
	first: scene("ACTIVE", 0, 0, 1, [0, 0, 0, 0, 0, 1], quiet, { first: true }),
	mixed: scene("KEEPING_UP", 1, 240, 2, [0, 0, 0, 0, 0, 4], [0, 0, 0, 0, 3, 1], { feedback: true }),
	delayed: scene("ACTIVE", 1, 4200, 0, [0, 0, 0, 0, 1, 0], quiet, { delayed: true }),
	idle: scene("IDLE", 0, 0, 0, quiet, quiet),
	recent: scene("IDLE", 0, 0, 0, [0, 1, 0, 0, 0, 0], [0, 0, 1, 0, 0, 0]),
	healthy: scene("KEEPING_UP", 3, 105, 4, [43, 44, 58, 51, 59, 54], [41, 48, 53, 52, 59, 55], {
		feedback: true,
	}),
	wave: scene("RECOVERING", 35, 1290, 13, [38, 60, 89, 85, 54, 46], [42, 49, 54, 66, 72, 65], {
		delayed: true,
		drain: 9341,
	}),
	stalled: scene("STALLED", 168, 35_200, 1, [16, 30, 19, 21, 6, 9], [7, 2, 1, 0, 0, 0], {
		delayed: true,
		growth: 21_600,
	}),
	recovering: scene("RECOVERING", 113, 11_400, 4, [38, 52, 31, 12, 2, 1], [9, 12, 11, 16, 19, 21], {
		delayed: true,
		drain: 22_768,
	}),
	draining: scene("RECOVERING", 67, 54_720, 4, [2, 0, 3, 2, 1, 1], [24, 22, 18, 16, 22, 19], {
		delayed: true,
		drain: 13_108,
	}),
	pileup: scene("FALLING_BEHIND", 819, 420_300, 3, [22, 18, 31, 42, 37, 44], [5, 4, 3, 6, 2, 1], {
		delayed: true,
		growth: 21_600,
		timeouts: true,
	}),
	noModel: scene("BLOCKED", 0, 0, 0, quiet, quiet, { model: true }),
	parallel: scene(
		"KEEPING_UP",
		7,
		71,
		60,
		[158, 166, 182, 193, 203, 210],
		[155, 167, 186, 192, 209, 211],
	),
};
