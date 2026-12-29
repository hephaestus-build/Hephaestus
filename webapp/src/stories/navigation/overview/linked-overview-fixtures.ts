import {
	practiceReviewOverview,
	practiceReviewTiming,
	reviews as reviewFixtures,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import {
	REVIEW_RANGE_DEFS,
	type ReviewRange,
} from "@/areas/reviews/admin/practice-reviews/review-range";
import { toUtcDayParam } from "@/lib/date-range-search";
import type { LaneSelection } from "./DayLanes";
import type { OverviewPeriod } from "./overview-period";
import type {
	MentoringActivity,
	PeriodModelUsage,
	PeriodUsage,
	ReasonCount,
	ReviewBucket,
	ReviewOverview,
	ReviewSummary,
	WorkspaceRunDay,
} from "./records";
import { groupsOf } from "./resource-groups";
import { snapshot } from "./review-flow-fixtures";
import { mergeBreakdowns } from "./review-timeline";

export type Workspace =
	| "normal"
	| "quiet"
	| "busy"
	| "broken"
	| "stalled"
	| "recovering"
	| "criteria"
	| "course"
	| "first"
	| "documents";

const DAY_MS = 86_400_000;
const asOf = practiceReviewOverview.to;
const today = Date.UTC(asOf.getUTCFullYear(), asOf.getUTCMonth(), asOf.getUTCDate());

/** The same day always gives the same number, whatever range asks for it. */
const noise = (age: number, salt = 1) =>
	Math.abs(Math.sin((age + 3) * 12.9898 * salt) * 43_758.5453) % 1;
const weekend = (age: number) => [0, 6].includes(new Date(today - age * DAY_MS).getUTCDay());

const REVIEWS: Record<Workspace, (age: number) => number> = {
	normal: (age) => {
		if (age === 0) {
			return 5 + snapshot.running;
		}
		return weekend(age)
			? Math.round(noise(age) * 0.7)
			: Math.round(noise(age) * (age < 30 ? 4 : 2.6));
	},
	quiet: (age) => Number([6, 15, 24, 41].includes(age)),
	busy: (age) =>
		Math.round((weekend(age) ? 310 : 1010) * (0.82 + noise(age) * 0.4) * (age === 0 ? 0.6 : 1)),
	broken: (age) => (weekend(age) ? 1 : 2 + Math.round(noise(age) * 5)),
	stalled: (age) => (weekend(age) ? 14 : 60 + Math.round(noise(age) * 45)) + (age === 0 ? 100 : 0),
	recovering: (age) =>
		(weekend(age) ? 14 : 60 + Math.round(noise(age) * 45)) + (age === 0 ? 90 : 0),
	criteria: (age) => (weekend(age) ? 0 : 1 + Math.round(noise(age) * 4)),
	// Teams submit before the end of the week, and the course started ten weeks ago.
	course: (age) =>
		age > 69
			? 0
			: Math.round((weekend(age) ? 35 : 95) * (0.6 + noise(age) * 0.8) * (1.4 - age / 90)),
	first: (age) => Number(age === 0),
	documents: (age) => (weekend(age) ? 0 : Math.round(noise(age) * 5)),
};

const KINDS: Record<string, [string, number][]> = {
	code: [
		["scm.pull_request", 0.7],
		["scm.issue", 0.2],
		["chat.thread", 0.1],
	],
	documents: [
		["docs.document", 0.5],
		["chat.thread", 0.3],
		["design.board", 0.2],
	],
};

/** How often each outcome falls on a practice, and how many of its results an admin found wrong. */
interface PracticeShape {
	practiceSlug: string;
	practiceName: string;
	weights: readonly [met: number, notMet: number, not: number, unknown: number];
	incorrect?: number;
}

const shape = (
	practiceName: string,
	weights: PracticeShape["weights"],
	incorrect?: number,
): PracticeShape => ({
	practiceSlug: practiceName.toLowerCase().replaceAll(/[^a-z]+/gu, "-"),
	practiceName,
	weights,
	incorrect,
});

const existing = (
	index: number,
	weights: PracticeShape["weights"],
	incorrect?: number,
): PracticeShape => {
	const { practiceSlug = "", practiceName = "" } = practiceReviewOverview.practices[index] ?? {};
	return { practiceSlug, practiceName, weights, incorrect };
};

const CODE = [
	existing(0, [5, 2, 2, 0]),
	existing(1, [2, 5, 1, 1], 2),
	existing(2, [3, 2, 2, 0]),
	existing(3, [2, 1, 1, 6]),
	existing(4, [1, 1, 1, 0]),
	shape("Keep each change small", [4, 2, 0, 0]),
	shape("Link the issue that asked for the change", [4, 1, 1, 0]),
	// In use, and no work called for it.
	shape("Make each migration reversible", [0, 0, 0, 0]),
];

const COURSE = [
	["Link the issue that asked for the change", 9, 3],
	["Explain why in the description", 6, 6],
	["Keep each change small", 5, 7],
	["Name branches after their issue", 9, 1],
	["Write commit messages that say why", 5, 5],
	["Ask for a review before merging", 8, 2],
	["Answer each review comment", 4, 3],
	["Review with questions, not orders", 3, 2],
	["Test the behavior you change", 4, 8],
	["Name tests after the behavior", 6, 3],
	["Cover the failure path", 2, 7],
	["Keep the build green", 8, 1],
	["Handle errors with their context", 3, 5],
	["Validate input at the boundary", 3, 3],
	["Keep secrets out of the code", 9, 0],
	["Keep controllers thin", 4, 3],
	["Remove dead code", 5, 2],
	["Name things for the reader", 6, 4],
	["Avoid duplicated logic", 4, 3],
	["Document each public interface", 3, 5],
	["Describe the setup in the README", 5, 1],
	["Write acceptance criteria", 4, 4],
	["Split large issues", 3, 3],
	["Record architecture decisions", 1, 1],
] as const;

const PRACTICES: Record<string, PracticeShape[]> = {
	code: CODE,
	// The same work, but one practice asks for something that this team never agreed on.
	criteria: CODE.map((practice, index) =>
		index === 1 ? { ...practice, weights: [1, 9, 1, 0], incorrect: 14 } : practice,
	),
	course: COURSE.map(([name, met, notMet], index) =>
		shape(name, [met, notMet, 1 + (index % 3), Number(index % 5 === 1)], index % 4 === 2 ? 3 : 0),
	),
	documents: [
		shape("Name the decision", [5, 2, 2, 0]),
		shape("Summarize for the reader", [2, 5, 1, 1]),
		shape("Give each action an owner", [3, 2, 2, 0]),
		shape("Close open questions", [2, 1, 1, 6]),
	],
};
const practicesOf = (workspace: Workspace) => PRACTICES[workspace] ?? CODE;

/** The practices in use in the workspace's order, as its practice list gives them. */
export const inUse = (workspace: Workspace) =>
	practicesOf(workspace).map(({ practiceSlug, practiceName }) => ({
		slug: practiceSlug,
		name: practiceName,
	}));

/** Whole numbers that keep the weights and add up to the total. */
function share(total: number, weights: readonly number[], shift = 0) {
	const sum = weights.reduce((n, weight) => n + weight, 0);
	let used = 0;
	let position = shift;
	return weights.map((weight) => {
		position += (weight / sum) * total;
		const count =
			Math.min(total, Math.round(position - shift * (1 - used / Math.max(1, total)))) - used;
		used += Math.max(0, count);
		return Math.max(0, count);
	});
}

function dayOf(workspace: Workspace, age: number) {
	const count = REVIEWS[workspace](age);
	const live = age === 0 && !["quiet", "broken"].includes(workspace);
	const running =
		new Map<Workspace, number>([
			["busy", 60],
			["normal", snapshot.running],
			["stalled", 1],
			["recovering", 4],
			["course", 3],
			["first", 1],
			["documents", 1],
		]).get(workspace) ?? 0;
	const queued =
		new Map<Workspace, number>([
			["busy", 7],
			["normal", snapshot.waiting],
			["stalled", 168],
			["recovering", 113],
			["course", 2],
		]).get(workspace) ?? 0;
	const RUNNING = live ? Math.min(count, running) : 0;
	const QUEUED = live ? Math.min(count - RUNNING, queued) : 0;
	const ended = count - RUNNING - QUEUED;
	const failed =
		workspace === "normal"
			? Number(ended > 0 && age === 12) * Math.min(3, ended) + Number(ended > 0 && age === 21)
			: Math.round(ended * (workspace === "busy" ? 0.012 + 0.03 * Number(age === 9) : 0.02));
	const FAILED = Math.min(ended, failed);
	const PARTIAL = Math.min(ended - FAILED, Math.round(ended * noise(age, 3) * 0.12));
	const CANCELLED = Math.min(ended - FAILED - PARTIAL, Math.round(ended * noise(age, 5) * 0.08));
	const reviews = {
		QUEUED,
		RUNNING,
		COMPLETE: ended - FAILED - PARTIAL - CANCELLED,
		PARTIAL,
		FAILED,
		CANCELLED,
	};
	const useful = reviews.COMPLETE + PARTIAL;
	const results = Math.round(useful * (1.7 + noise(age, 7) * 1.4));
	const recent = workspace === "normal" && age < 6;
	const [met = 0, notMet = 0, not = 0, unknown = 0] = share(
		results,
		recent ? [40, 26, 6, 38] : [54, 31, 12, 3],
		noise(age, 2) * 0.4,
	);
	const feedback = workspace === "documents" ? 0 : Math.min(results, Math.round(useful * 0.75));
	const undelivered = workspace === "broken" && age < 3 ? feedback : 0;
	const WITHHELD = undelivered ? 0 : Math.round(feedback * noise(age, 4) * 0.3);
	return {
		reviews,
		results: { MET: met, NOT_MET: notMet, DOES_NOT_APPLY: not, COULD_NOT_DETERMINE: unknown },
		feedback: { DELIVERED: feedback - undelivered - WITHHELD, WITHHELD, FAILED: undelivered },
	};
}

const sum = (counts: Record<string, number>) =>
	Object.values(counts).reduce((n, value) => n + value, 0);

const PEOPLE = new Map<Workspace, number>([
	["quiet", 1],
	["busy", 640],
	["course", 118],
	["stalled", 46],
	["recovering", 46],
]);
const PROVIDERS = new Map<string, NonNullable<ReviewSummary["item"]["provider"]>>([
	["chat.thread", "SLACK"],
	["docs.document", "OUTLINE"],
	["design.board", "FIGMA"],
]);
const place = (reason: string, count: number): ReasonCount => ({ reason, count, description: "" });

/** Every total is the sum of its days, as the server's are. */
export function overviewPeriod(
	workspace: Workspace,
	range: ReviewRange,
	previous = false,
	daily = false,
): OverviewPeriod & Required<Pick<OverviewPeriod, "activity" | "usage">> {
	const axis = range === "today" ? "7d" : range;
	const length = axis === "all" ? 60 : REVIEW_RANGE_DEFS[axis].days;
	const offset = previous ? length : 0;
	const from = new Date(today - (length - 1 + offset) * DAY_MS);
	const to = previous ? new Date(today - (length - 1) * DAY_MS) : asOf;
	const source = workspace === "documents" ? "documents" : "code";
	const kinds = KINDS[source] ?? [];
	const days: WorkspaceRunDay[] = [];
	const models: PeriodModelUsage[] = [];
	let buckets: ReviewBucket[] = [];
	const shapes = practicesOf(workspace);
	const practices = shapes.map(({ practiceSlug, practiceName, incorrect = 0 }) => ({
		practiceSlug,
		practiceName,
		group: null,
		feedback: null,
		resultsMarkedIncorrect: previous || workspace === "quiet" ? 0 : incorrect,
		results: { met: 0, notMet: 0, doesNotApply: 0, couldNotDetermine: 0 },
	}));
	for (let index = 0; index < length; index += 1) {
		const age = length - 1 - index + offset;
		const day = new Date(today - age * DAY_MS);
		const { reviews, results, feedback } = dayOf(workspace, age);
		const count = sum(reviews);
		const currentItems = workspace === "normal" && age === 0 ? snapshot.head : [];
		const perKind = share(
			count - currentItems.length,
			kinds.map(([, weight]) => weight),
			noise(age, 6) * 0.5,
		);
		const workKinds = Object.fromEntries(kinds.map(([kind], i) => [kind, perKind[i] ?? 0]));
		for (const { item } of currentItems) {
			workKinds[item.kind] = (workKinds[item.kind] ?? 0) + 1;
		}
		buckets.push({
			start: day,
			reviews: count,
			results: sum(results),
			feedback: sum(feedback),
			breakdown: {
				reviews,
				results,
				feedback,
				workKinds,
			},
		});
		for (const [part, [key, field]] of (
			[
				["MET", "met"],
				["NOT_MET", "notMet"],
				["DOES_NOT_APPLY", "doesNotApply"],
				["COULD_NOT_DETERMINE", "couldNotDetermine"],
			] as const
		).entries()) {
			const own = shapes.map(({ weights }) => weights[part] ?? 0);
			// Each day starts at another practice, so that few results do not all fall on the first.
			const start = Math.floor(noise(age, 8 + part) * own.length);
			const turned = share(results[key], [...own.slice(start), ...own.slice(0, start)]);
			for (const [i, n] of turned.entries()) {
				const practice = practices[(i + start) % own.length];
				if (practice) {
					practice.results[field] += n;
				}
			}
		}
		const record = (operation: string, amount: number, outcome?: string, waiting = false) => {
			if (amount === 0) {
				return;
			}
			const seconds = operation === "REVIEW" ? 90 + Math.round(noise(age, 9) * 170) : 9 + (age % 9);
			const active = waiting ? "QUEUED" : "LEASED";
			days.push({
				day,
				operation,
				state: outcome === undefined ? active : "ENDED",
				amount,
				outcome,
				retried: 0,
				waiting: waiting ? undefined : amount * (3 + (age % 4)),
				elapsed: outcome === undefined ? undefined : amount * seconds,
			});
			if (!waiting) {
				const main = operation === "REVIEW" || operation === "CALIBRATION";
				models.push({
					day,
					operation: main ? operation : "MENTORING",
					model: main ? "Spruce" : "Spruce Mini",
					funding: main ? "WORKSPACE" : "INSTANCE",
					inputTokens: amount * (main ? 3900 : 1200),
					cacheReadTokens: amount * (main ? 9100 : 1700),
					cacheWriteTokens: amount * 510,
					reasoningTokens: amount * 90,
					outputTokens: amount * 410,
					confirmedUsd: amount * (main ? 0.15 + noise(age, 9) * 0.16 : 0.018),
					unmeasured: 0,
				});
			}
		};
		record("REVIEW", reviews.COMPLETE + reviews.PARTIAL, "COMPLETED");
		record("REVIEW", reviews.FAILED, "FAILED");
		record("REVIEW", reviews.CANCELLED, "CANCELLED");
		record("REVIEW", reviews.RUNNING);
		record("REVIEW", reviews.QUEUED, undefined, true);
		record("FEEDBACK", Math.ceil(sum(feedback) / 2), "COMPLETED");
		const talk = new Map<Workspace, number>([
			["quiet", Number(age === 3 || age === 15)],
			["first", 0],
			["busy", 140],
			["course", 8 + Math.round(noise(age, 11) * 14)],
		]).get(workspace);
		const messages = talk ?? Math.round(noise(age, 11) * 3);
		const failed = Number(messages > 0 && age % 13 === 4);
		const talking = Number(age === 0 && messages > 0 && workspace === "normal");
		record("TURN", Math.max(0, messages - failed - talking), "COMPLETED");
		record("TURN", failed, "DEADLINE");
		record("TURN", talking);
		const tests = ["quiet", "first", "broken"].includes(workspace) ? 0 : Number(age % 9 === 2) * 2;
		record("CALIBRATION", tests, "COMPLETED");
	}
	const all = mergeBreakdowns(buckets);
	const total = (stage: "reviews" | "results" | "feedback", key: string) => all[stage]?.[key] ?? 0;
	const withheldCount = total("feedback", "WITHHELD");
	const failedCount = total("feedback", "FAILED");
	const failedReviews = total("reviews", "FAILED");
	let bucket: ReviewOverview["bucket"] = "DAY";
	if (!daily && length > 31) {
		bucket = length > 184 ? "MONTH" : "WEEK";
		buckets = Array.from(
			groupsOf(buckets, ({ start }) =>
				bucket === "MONTH"
					? Date.UTC(start.getUTCFullYear(), start.getUTCMonth())
					: start.getTime() - ((start.getUTCDay() + 6) % 7) * DAY_MS,
			),
			([time, rows]) => ({
				start: new Date(time),
				breakdown: mergeBreakdowns(rows),
				reviews: rows.reduce((n, row) => n + (row.reviews ?? 0), 0),
				results: rows.reduce((n, row) => n + (row.results ?? 0), 0),
				feedback: rows.reduce((n, row) => n + (row.feedback ?? 0), 0),
			}),
		);
	}
	const overview: ReviewOverview = {
		bucket,
		buckets,
		from,
		to,
		// As the server does: only practices with results, and those of most reviews first.
		practices: practices
			.filter(({ results }) => sum(results) > 0)
			.sort((a, b) => sum(b.results) - sum(a.results)),
		workKinds: all.workKinds ?? {},
		resultsMarkedIncorrect: practices
			.filter(({ results }) => sum(results) > 0)
			.reduce((n, practice) => n + practice.resultsMarkedIncorrect, 0),
		failedReviews: failedReviews ? { EXECUTION_FAILED: failedReviews } : {},
		failedFeedback: {},
		withheldFeedback: withheldCount ? { NOT_SENT_AGAIN: withheldCount } : {},
		reviews: {
			queued: total("reviews", "QUEUED"),
			running: total("reviews", "RUNNING"),
			complete: total("reviews", "COMPLETE"),
			partial: total("reviews", "PARTIAL"),
			failed: failedReviews,
			cancelled: total("reviews", "CANCELLED"),
		},
		results: {
			met: total("results", "MET"),
			notMet: total("results", "NOT_MET"),
			doesNotApply: total("results", "DOES_NOT_APPLY"),
			couldNotDetermine: total("results", "COULD_NOT_DETERMINE"),
		},
		feedback: {
			delivered: total("feedback", "DELIVERED"),
			withheld: withheldCount,
			failed: failedCount,
			ready: 0,
			rejected: 0,
			replaced: 0,
			unconfirmed: 0,
		},
	};
	const turns = days
		.filter(({ operation }) => operation === "TURN")
		.reduce((n, row) => n + row.amount, 0);
	const tests = days
		.filter(({ operation }) => operation === "CALIBRATION")
		.reduce((n, row) => n + row.amount, 0);
	const activity: MentoringActivity = {
		asOf,
		active: [],
		days,
		testDays: [],
		turns,
		knownParticipants: Math.min(PEOPLE.get(workspace) ?? 11, turns),
		calibration: tests
			? {
					practices: 2,
					versions: Math.min(4, tests),
					savedCases: Math.min(3, tests),
					comparisons: tests / 2,
					complete: tests,
					cancelled: 0,
					failed: 0,
					partial: 0,
					queued: 0,
					running: 0,
				}
			: undefined,
	};
	const usage: PeriodUsage = {
		from,
		to,
		partialHistory: false,
		models,
		totals: Array.from(
			groupsOf(models, ({ funding }) => funding),
			([funding, rows]) => ({
				funding,
				confirmedUsd: rows.reduce((n, row) => n + row.confirmedUsd, 0),
				unmeasured: 0,
			}),
		),
	};
	const delivered = overview.feedback?.delivered ?? 0;
	const [github = 0, gitlab = 0, inside = 0] = share(delivered, [10, 5, 7]);
	return {
		overview,
		activity,
		usage,
		timing: {
			...practiceReviewTiming,
			total: delivered
				? { count: delivered, medianSeconds: 265, p90Seconds: 550 }
				: { count: 0, medianSeconds: null, p90Seconds: null },
		},
		withheld: [place("GITHUB", withheldCount)],
		delivered: [place("GITHUB", github), place("GITLAB", gitlab), place("PRACTICE_PAGES", inside)],
	};
}

const TITLES = {
	code: [
		"Drop the unused league columns",
		"Simplify upload retries",
		"Fix sign-in redirect",
		"Allow larger invoices",
		"Keep search filters",
	],
	documents: [
		"Decision: one release train",
		"Interview notes, round two",
		"Onboarding journey",
		"Planning for the open day",
		"Budget request 2027",
	],
};

/** Newest first, with the statuses, results and kinds that the days' counts name. */
export function workOf(workspace: Workspace, period: OverviewPeriod, selection?: LaneSelection) {
	const { buckets } = period.overview;
	const from = selection?.from ?? 0;
	const shown = buckets.slice(from, (selection?.to ?? buckets.length - 1) + 1);
	const [sample] = reviewFixtures;
	const total = shown.reduce((n, { reviews }) => n + (reviews ?? 0), 0);
	const list: ReviewSummary[] = [];
	const source = workspace === "documents" ? "documents" : "code";
	for (const bucket of [...shown].reverse()) {
		const { reviews = {}, results = {}, workKinds = {} } = bucket.breakdown ?? {};
		const statuses = Object.entries(reviews).flatMap(([status, count]) =>
			Array.from({ length: Math.min(5, count) }, () => status),
		);
		const kinds = Object.entries(workKinds).flatMap(([kind, count]) =>
			Array.from({ length: Math.min(5, count) }, () => kind),
		);
		const finished = statuses.filter(
			(status) => status === "COMPLETE" || status === "PARTIAL",
		).length;
		const spread = (key: string) =>
			share(
				results[key] ?? 0,
				Array.from({ length: Math.max(1, finished) }, () => 1),
			);
		const met = spread("MET");
		const notMet = spread("NOT_MET");
		const unknown = spread("COULD_NOT_DETERMINE");
		const none = spread("DOES_NOT_APPLY");
		let done = 0;
		for (const [index, status] of statuses.entries()) {
			if (!sample || list.length === 5) {
				break;
			}
			const active =
				workspace === "normal" && (status === "QUEUED" || status === "RUNNING")
					? snapshot.head[index]
					: undefined;
			const kind = active?.item.kind ?? kinds[0] ?? "scm.pull_request";
			kinds.splice(kinds.indexOf(kind), 1);
			const position = list.length;
			const ended = status === "COMPLETE" || status === "PARTIAL";
			const createdAt = new Date(
				Math.min(
					bucket.start.getTime() + (15 - index * 1.4) * 3_600_000,
					asOf.getTime() - (index + 1) * 240_000,
				),
			);
			list.push({
				...sample,
				id: `${sample.id.slice(0, -3)}${100 + from + position}`,
				status,
				stopReason: status === "FAILED" ? "EXECUTION_FAILED" : null,
				createdAt: active?.since ?? createdAt,
				orderedAt: createdAt,
				item: active?.item ?? {
					id: `item-${from}-${position}`,
					kind,
					label: kind.startsWith("scm.") ? `#${1436 - from - position}` : "Reviewed work",
					title: TITLES[source][(from + position) % 5],
					provider: PROVIDERS.get(kind) ?? "GITHUB",
				},
				results: ended
					? {
							met: met[done] ?? 0,
							notMet: notMet[done] ?? 0,
							couldNotDetermine: unknown[done] ?? 0,
							doesNotApply: none[done] ?? 0,
						}
					: null,
			});
			done += Number(ended);
		}
	}
	return { status: "ready" as const, reviews: list, total };
}

export const scopeOf = ({ overview: { from, to } }: OverviewPeriod) => ({
	from: toUtcDayParam(from),
	to: toUtcDayParam(to),
	liveOnly: true as const,
	utcDates: true as const,
});
