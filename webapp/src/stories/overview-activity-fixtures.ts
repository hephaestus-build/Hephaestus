import type {
	MentoringActivity,
	PeriodUsage,
	ReviewOverview,
	WorkspaceRunDay,
	PeriodModelUsage,
} from "@/api/types.gen";
import { usageReport } from "@/areas/ai-models/admin/usage/fixtures";
import { groupsOf } from "@/areas/reviews/admin/overview/resource-groups";
import { loads } from "@/areas/reviews/admin/overview/review-flow-fixtures";
import { mergeBreakdowns } from "@/areas/reviews/admin/overview/review-timeline";
import {
	practiceReviewOverview,
	practiceReviewTiming,
	quietPracticeReviewOverview,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import {
	REVIEW_RANGE_DEFS,
	type ReviewRange,
} from "@/areas/reviews/admin/practice-reviews/review-range";
import { toUtcDayParam } from "@/lib/date-range-search";

export type Phase = "new" | "first" | "busy" | "held" | "quiet" | "recovered" | "fault";
const dayMs = 86_400_000;
const asOf = practiceReviewOverview.to;
const today = Date.UTC(asOf.getUTCFullYear(), asOf.getUTCMonth(), asOf.getUTCDate());

function reviewCounts(phase: Phase, active: boolean, sampled: number) {
	if (active && phase === "busy") {
		const { profile, running, waiting } = loads.mixed;
		return { reviews: profile.arrived, running, queued: waiting };
	}
	return {
		reviews: sampled,
		running: Number(active && phase === "first"),
		queued: Number(active && (phase === "held" || phase === "fault")),
	};
}

/** One timeline supplies the charts, resource breakdown and comparison periods. */
export function activityPeriod(phase: Phase, range: ReviewRange, previous = false) {
	const history = phase !== "new" && phase !== "first";
	const length = range === "all" ? 60 : REVIEW_RANGE_DEFS[range].days;
	const offset = previous ? length : 0;
	const from = new Date(today - (length - 1 + offset) * dayMs);
	const to = previous ? new Date(today - (length - 1) * dayMs) : asOf;
	const days: WorkspaceRunDay[] = [];
	const models: PeriodModelUsage[] = [];
	const overview: ReviewOverview = {
		...quietPracticeReviewOverview,
		from,
		to,
		workKinds: {},
		buckets: [],
		reviews: { ...quietPracticeReviewOverview.reviews },
	};
	let total = 0;
	let results = 0;

	let feedback = 0;
	let turns = 0;
	let failed = 0;
	let withheld = 0;
	for (let index = 0; index < length; index += 1) {
		const age = length - 1 - index + offset;
		const start = new Date(today - age * dayMs);
		const sample = practiceReviewOverview.buckets.at(-1 - (age % 30));
		const active = age === 0;
		const live = history && age < 60 && (age < 30 || age % 3 !== 0);
		const busy = active && phase === "busy";
		const sampled = live ? (sample?.reviews ?? 0) : Number(active && phase === "first");
		const { reviews, running, queued } = reviewCounts(phase, active, sampled);
		const produced = live ? (sample?.results ?? 0) : 0;
		const sent = live ? (sample?.feedback ?? 0) : 0;
		const count = live && age % 4 !== 1 ? 1 + (age % 3) : 0;
		const broken = Number(live && age % 11 === 3 && reviews > 0);
		const skipped = Number(live && age % 7 === 1 && sent > 0);
		const pending = Number(busy);
		const error = Number(count > 0 && age % 13 === 4);
		const cancelled = Number(count > 0 && age % 17 === 2);
		overview.buckets.push({
			start,
			reviews,
			results: produced,
			feedback: sent,
			breakdown: {
				reviews: {
					RUNNING: running,
					QUEUED: queued,
					FAILED: broken,
					COMPLETE: reviews - running - queued - broken,
				},
				feedback: { DELIVERED: sent - skipped, WITHHELD: skipped },
			},
		});
		total += reviews;
		results += produced;
		feedback += sent;
		turns += count;
		failed += broken;
		withheld += skipped;
		overview.reviews.running += running;
		overview.reviews.queued += queued;
		const record = (operation: string, amount: number, outcome?: string, waiting = false) => {
			if (amount <= 0) {
				return;
			}
			const elapsed = amount * (operation === "REVIEW" ? 80 + ((age * 59) % 181) : 8 + (age % 13));
			const activeState = waiting ? "QUEUED" : "LEASED";
			days.push({
				day: start,
				operation,
				state: outcome === undefined ? activeState : "ENDED",
				amount,
				outcome,
				retried: outcome === "FAILED" ? 1 : 0,
				waiting: waiting ? undefined : amount * 3,
				elapsed: outcome === undefined ? undefined : elapsed,
				completionSeconds: outcome === "COMPLETED" ? elapsed + amount * 3 : undefined,
			});
			if (waiting) {
				return;
			}
			models.push({
				day: start,
				operation: operation === "TURN" || operation === "FEEDBACK" ? "MENTORING" : operation,
				model: operation === "REVIEW" ? "GPT-5.4" : "GPT-5.4 mini",
				funding: operation === "REVIEW" ? "WORKSPACE" : "INSTANCE",
				inputTokens: amount * 3261,
				cacheReadTokens: amount * 6450,
				cacheWriteTokens: amount * 510,
				reasoningTokens: amount * 90,
				outputTokens: amount * 410,
				confirmedUsd: amount * (operation === "REVIEW" ? 0.24 : 0.018),
				unmeasured: 0,
			});
		};
		record("REVIEW", reviews - broken - running - queued, "COMPLETED");
		record("REVIEW", broken, "FAILED");
		record("REVIEW", running);
		record("REVIEW", queued, undefined, true);
		record("TURN", count - error - cancelled - pending, "COMPLETED");
		record("TURN", error, "DEADLINE");
		record("TURN", cancelled, "CANCELLED");
		record("TURN", pending);
		record("FEEDBACK", Math.ceil(sent / 2) + pending, "COMPLETED");
		record("CALIBRATION", pending + (live && age % 9 === 2 ? 2 : 0), "COMPLETED");
		record("CALIBRATION", pending);
	}
	overview.reviews.partial = Math.floor(total / 19);
	overview.reviews.cancelled = Math.floor(total / 26);
	overview.reviews.complete =
		total -
		failed -
		overview.reviews.running -
		overview.reviews.queued -
		overview.reviews.partial -
		overview.reviews.cancelled;

	overview.reviews.failed = failed;
	if (failed > 0) {
		overview.failedReviews = { EXECUTION_FAILED: failed };
	}
	if (withheld > 0) {
		overview.withheldFeedback = { NOT_SENT_AGAIN: withheld };
	}
	const issues = Math.floor(total / 5);
	const threads = Math.floor(total / 9);
	overview.workKinds = {
		"scm.pull_request": total - issues - threads,
		"scm.issue": issues,
		"chat.thread": threads,
	};
	const notMet = Math.floor(results / 3);

	const doesNotApply = Math.floor(results / 9);
	const couldNotDetermine = Math.floor(results / 25);
	overview.results = {
		met: results - notMet - doesNotApply - couldNotDetermine,
		notMet,
		couldNotDetermine,
		doesNotApply,
	};
	fillBreakdowns(overview);
	groupDays(overview, length);
	const practices = practiceReviewOverview.practices.slice(0, 4);
	overview.practices = practices.map((practice, index) => {
		const split = (count: number) => Math.floor((count + index) / practices.length);
		return {
			...practice,
			feedback: null,
			resultsMarkedIncorrect: 0,
			results: {
				met: split(results - notMet - doesNotApply - couldNotDetermine),
				notMet:
					Math.floor(notMet * ((index + 1) / practices.length) ** 2) -
					Math.floor(notMet * (index / practices.length) ** 2),
				doesNotApply: split(doesNotApply),
				couldNotDetermine: split(couldNotDetermine),
			},
		};
	});
	overview.feedback = {
		delivered: feedback - withheld,
		withheld,
		failed: 0,
		ready: 0,
		rejected: 0,
		replaced: 0,
		unconfirmed: 0,
	};
	const activity: MentoringActivity = {
		calibration: practiceTests(days),
		testDays: Array.from(
			groupsOf(
				days.filter((row) => row.operation === "CALIBRATION"),
				(row) => row.day,
			),
			([day, rows]) => ({
				day,
				amount: rows.reduce((n, r) => n + r.amount, 0),
				queued: 0,
				cancelled: 0,
				running: rows.reduce((n, r) => n + (r.state === "LEASED" ? r.amount : 0), 0),
				complete: rows.reduce((n, r) => n + (r.state === "ENDED" ? r.amount : 0), 0),
				failed: 0,
				partial: 0,
			}),
		),
		asOf,
		active: [],
		turns,
		knownParticipants: Math.min(11, turns),
		days,
		turnLimit: 8,
	};
	const usage: PeriodUsage = {
		from,
		to,
		partialHistory: false,
		models,
		totals: Array.from(
			groupsOf(models, (row) => row.funding),
			([funding, rows]) => ({
				funding,
				confirmedUsd: rows.reduce((sum, row) => sum + row.confirmedUsd, 0),
				unmeasured: 0,
			}),
		),
	};
	const empty = { count: 0, medianSeconds: null, p90Seconds: null };
	const comments = Math.min(overview.reviews.complete, feedback - withheld);
	const timing = {
		...practiceReviewTiming,
		total: comments > 0 ? { count: comments, medianSeconds: 265, p90Seconds: 550 } : empty,
		from,
		to,
		queue: total ? { count: total, medianSeconds: 3, p90Seconds: 9 } : empty,
		model: overview.reviews.complete
			? { count: overview.reviews.complete, medianSeconds: 180, p90Seconds: 260 }
			: empty,
	};
	const scope = {
		from: toUtcDayParam(from),
		to: toUtcDayParam(to),
		liveOnly: true as const,
		utcDates: true as const,
	};
	const { locations, withheldLocations } = destinations(feedback, withheld);
	return { overview, activity, usage, timing, scope, locations, withheldLocations };
}

function groupDays(overview: ReviewOverview, length: number) {
	if (length > 31) {
		overview.bucket = length > 184 ? "MONTH" : "WEEK";
		const groups = groupsOf(overview.buckets, ({ start }) =>
			overview.bucket === "MONTH"
				? Date.UTC(start.getUTCFullYear(), start.getUTCMonth())
				: start.getTime() - ((start.getUTCDay() + 6) % 7) * dayMs,
		);
		overview.buckets = Array.from(groups, ([time, rows]) => ({
			start: new Date(time),
			breakdown: mergeBreakdowns(rows),
			reviews: rows.reduce((n, r) => n + (r.reviews ?? 0), 0),
			results: rows.reduce((n, r) => n + (r.results ?? 0), 0),
			feedback: rows.reduce((n, r) => n + (r.feedback ?? 0), 0),
		}));
	}
}

function destinations(feedback: number, withheld: number) {
	const posted = feedback - withheld;
	const cards = Math.floor(posted / 3);
	const notes = Math.floor(posted / 4);
	const locations =
		posted === 0
			? undefined
			: {
					status: "ready" as const,
					counts: [
						{ reason: "GITHUB", count: posted - cards - notes, description: "On GitHub" },
						{ reason: "GITLAB", count: notes, description: "On GitLab" },
						{ reason: "PRACTICE_PAGES", count: cards, description: "In Hephaestus" },
					],
				};
	const withheldLocations = withheld
		? {
				status: "ready" as const,
				counts: [{ reason: "GITHUB", count: withheld, description: "On GitHub" }],
			}
		: undefined;
	return { locations, withheldLocations };
}

function fillBreakdowns(overview: ReviewOverview) {
	const result = overview.results;
	if (!result) {
		return;
	}
	const statuses = split({
		COMPLETE: overview.reviews.complete,
		PARTIAL: overview.reviews.partial,
		CANCELLED: overview.reviews.cancelled,
	});
	const work = split(overview.workKinds);
	const outcomes = split({
		MET: result.met,
		NOT_MET: result.notMet,
		DOES_NOT_APPLY: result.doesNotApply,
		COULD_NOT_DETERMINE: result.couldNotDetermine,
	});
	for (const row of overview.buckets) {
		if (!row.breakdown?.reviews) {
			continue;
		}
		const active = row.breakdown.reviews;
		row.breakdown.reviews = { ...active, COMPLETE: 0, ...statuses(active.COMPLETE ?? 0) };
		row.breakdown.workKinds = work(row.reviews ?? 0);
		row.breakdown.results = outcomes(row.results ?? 0);
	}
}

const split = (counts: Record<string, number | null>) => {
	const entries = Object.entries(counts)
		.flatMap(([key, count]) =>
			Array.from({ length: count ?? 0 }, (_, i) => ({ key, position: (i + 0.5) / (count ?? 1) })),
		)
		.sort((a, b) => a.position - b.position);
	return (n: number) => {
		const chunk: Record<string, number> = {};
		for (const { key } of entries.splice(0, n)) {
			chunk[key] = (chunk[key] ?? 0) + 1;
		}
		return chunk;
	};
};

function practiceTests(days: WorkspaceRunDay[]): MentoringActivity["calibration"] {
	const runs = days.filter((day) => day.operation === "CALIBRATION");
	const tests = runs.reduce((n, r) => n + r.amount, 0);
	const testing = runs.filter((day) => day.state === "LEASED").reduce((n, r) => n + r.amount, 0);
	const pairs = Math.floor(tests / 2);
	return tests > 0
		? {
				practices: Math.min(pairs, 2),
				versions: Math.min(tests, 4),
				queued: 0,
				running: testing,
				complete: tests - testing,
				failed: 0,
				partial: 0,
				cancelled: 0,
				savedCases: Math.ceil(pairs / 2),
				comparisons: pairs,
			}
		: undefined;
}

/** The live cap stays on the current month when a reader changes the activity range. */
export function monthlyBudget(phase: Phase) {
	const report = usageReport(asOf.toISOString().slice(0, 7));
	const rows = activityPeriod(phase, "all").usage.models.filter(
		(r) => r.day.toISOString().slice(0, 7) === report.month,
	);
	const spend = (funding: string) =>
		rows.filter((r) => r.funding === funding).reduce((n, r) => n + r.confirmedUsd, 0);
	const shared = spend("INSTANCE");
	const held = phase === "held";
	report.instanceTotalCostUsd = shared;
	report.instanceMonthlyBudgetUsd = held ? shared : 3;
	report.instanceBudgetVerdict = held ? "EXHAUSTED" : "WITHIN";
	report.instancePaused = held;
	report.ownProviderInUse = true;
	report.ownProviderTotalCostUsd = spend("WORKSPACE");
	report.ownProviderBudgetChoice = "LIMIT";
	report.ownProviderMonthlyBudgetUsd = 20;
	return { status: "ready" as const, report };
}
