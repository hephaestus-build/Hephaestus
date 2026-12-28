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
	verdict: string,
	waiting: number,
	oldest: number,
	running: number,
	arrivals: number[],
	finishes: number[],
	options: { model?: boolean; timeouts?: boolean; drain?: number; growth?: number } = {},
) {
	const preparing = Number(running > 3);
	const composing = Number(running > 6);
	const open = waiting + running;
	let remaining = open;
	const pace = arrivals.map((arrived, i) => ({
		start: ago((6 - i) * 3600),
		arrived,
		finished: finishes[i] ?? 0,
		other: options.timeouts ? Math.min(arrived, 4) : 0,
		open: 0,
	}));
	for (const point of pace.toReversed()) {
		point.open = remaining;
		remaining += point.finished + point.other - point.arrived;
	}
	const holds = options.model ? [{ reason: "MODEL", amount: 7635, oldest: ago(5 * 86400) }] : [];
	const stages = [
		{ name: "PREPARING", amount: preparing, median: 41, p90: 95 },
		{ name: "REVIEW", amount: running - preparing - composing, median: 420, p90: 1860 },
		{ name: "FEEDBACK", amount: composing, median: 26, p90: 87 },
	];
	const active = names.slice(0, running).map((title, i) => {
		const source = i % 2 === 0 ? reviewQueueHead.runningLong : reviewQueueHead.runningShort;
		const stage = i === 1 && preparing ? "PREPARING" : i === 2 && composing ? "FEEDBACK" : "REVIEW";
		const seconds =
			[options.timeouts ? 2250 : 336, preparing ? 37 : 228, composing ? 27 : 122, 251, 112][i] ?? 0;
		return {
			stage,
			since: ago(seconds),
			item: {
				...source,
				reviewId: source.reviewId.slice(0, -1) + i,
				jobId: source.jobId.slice(0, -1) + i,
				item: { ...source.item, title, label: "#" + (610 + i) },
				attempt: options.timeouts && i === 0 ? 4 : 1,
				since: ago(seconds),
			},
		};
	});
	return {
		...busyReviewQueue,
		waiting,
		oldestWaitingSince: waiting ? ago(oldest) : null,
		running,
		heldForBudget: 0,
		head: active.map((row) => row.item),
		profile: {
			arrived: arrivals.at(-1) ?? 0,
			finished: finishes.at(-1) ?? 0,
			next: [],
			groups: [],
			flow: {
				verdict,
				pace,
				stages,
				holds,
				active,
				timeouts: options.timeouts ? 8 : 0,
				growingSince: options.growth ? ago(options.growth) : undefined,
				drainSeconds: options.drain,
			},
		},
	};
}
const quiet = [0, 0, 0, 0, 0, 0];
export const loads = {
	idle: scene("IDLE", 0, 0, 0, quiet, quiet),
	healthy: scene("KEEPING_UP", 3, 105, 11, [43, 44, 58, 51, 61, 57], [41, 48, 53, 52, 60, 55]),
	wave: scene("RECOVERING", 35, 1290, 13, [38, 60, 89, 85, 54, 46], [42, 49, 54, 66, 72, 65], {
		drain: 9146,
	}),
	stalled: scene("STALLED", 168, 35200, 1, [16, 30, 19, 21, 6, 9], [7, 2, 1, 0, 0, 0], {
		growth: 21600,
	}),
	draining: scene("RECOVERING", 67, 54720, 4, [2, 0, 3, 2, 1, 1], [24, 22, 18, 16, 22, 19], {
		drain: 13108,
	}),
	pileup: scene("FALLING_BEHIND", 819, 420300, 3, [22, 18, 31, 42, 37, 44], [5, 4, 3, 6, 2, 1], {
		growth: 21600,
		timeouts: true,
	}),
	noModel: scene("BLOCKED", 0, 0, 0, quiet, quiet, { model: true }),
	parallel: scene(
		"KEEPING_UP",
		7,
		71,
		60,
		[158, 166, 182, 193, 204, 212],
		[155, 167, 186, 192, 209, 211],
	),
};
