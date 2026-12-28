import type {
	MentoringActivity,
	PeriodUsage,
	ReviewOverview,
	WorkspaceRunDay,
	PeriodModelUsage,
} from "@/api/types.gen";
import {
	practiceReviewOverview,
	reviewFeedback,
	practiceReviewTiming,
	quietPracticeReviewOverview,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import {
	REVIEW_RANGE_DEFS,
	type ReviewRange,
} from "@/areas/reviews/admin/practice-reviews/review-range";
import { toUtcDayParam } from "@/lib/date-range-search";
import { groupsOf } from "./resource-groups";

export type Phase = "new" | "first" | "busy" | "held" | "quiet" | "recovered" | "fault";
const dayMs = 86_400_000;
const asOf = practiceReviewOverview.to;
const today = Date.UTC(asOf.getUTCFullYear(), asOf.getUTCMonth(), asOf.getUTCDate());

/** One timeline supplies the charts, selected date, resource breakdown and comparison periods. */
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
		const sample = practiceReviewOverview.buckets.at(-1 - ((age + (age >= 30 ? 4 : 0)) % 30));
		const active = age === 0;
		const live = history && age < 60;
		const reviews = live ? (sample?.reviews ?? 0) : Number(active && phase === "first");
		const produced = live ? (sample?.results ?? 0) : 0;
		const sent = live ? (sample?.feedback ?? 0) : 0;
		const count = live && age % 4 !== 1 ? 1 + (age % 3) : 0;
		const broken = Number(live && age % 11 === 3 && reviews > 0);
		const skipped = Number(live && age % 7 === 1 && sent > 0);
		const pending = Number(active && phase === "busy");
		const running = pending + Number(active && phase === "first");
		const queued = Number(active && (phase === "busy" || phase === "held" || phase === "fault"));
		const error = Number(count > 0 && age % 13 === 4);
		const cancelled = Number(count > 0 && age % 17 === 2);
		overview.buckets.push({ start, reviews, results: produced, feedback: sent });
		total += reviews;
		results += produced;
		feedback += sent;
		turns += count;
		failed += broken;
		withheld += skipped;
		overview.reviews.running += running;
		overview.reviews.queued += queued;
		const record = (operation: string, amount: number, outcome?: string) => {
			if (amount <= 0) {
				return;
			}
			const elapsed = amount * (operation === "REVIEW" ? 180 : 14);
			days.push({
				day: start,
				operation,
				amount,
				outcome,
				retried: outcome === "FAILED" ? 1 : 0,
				waiting: amount * 3,
				elapsed: outcome === undefined ? undefined : elapsed,
				response: outcome === "COMPLETED" ? elapsed + amount * 3 : undefined,
			});
			if (outcome === undefined && operation === "REVIEW" && queued && !running) {
				return;
			}
			models.push({
				day: start,
				operation: operation === "TURN" || operation === "FEEDBACK" ? "MENTORING" : operation,
				model: operation === "REVIEW" ? "GPT-4o" : "GPT-4o mini",
				funding: operation === "REVIEW" ? "WORKSPACE" : "INSTANCE",
				inputTokens: amount * 3261,
				outputTokens: amount * 410,
				confirmedUsd: amount * (operation === "REVIEW" ? 0.24 : 0.018),
				unmeasured: 0,
			});
		};
		record("REVIEW", reviews - broken - running - queued, "COMPLETED");
		record("REVIEW", broken, "FAILED");
		record("REVIEW", running + queued);
		record("TURN", count - error - cancelled - pending, "COMPLETED");
		record("TURN", error, "DEADLINE");
		record("TURN", cancelled, "CANCELLED");
		record("TURN", pending);
		record("FEEDBACK", sent, "COMPLETED");
		record("FEEDBACK", pending);
		record("CALIBRATION", pending, "COMPLETED");
		record("CALIBRATION", pending);
	}
	overview.reviews.complete = total - failed - overview.reviews.running - overview.reviews.queued;
	overview.reviews.failed = failed;
	if (failed > 0) {
		overview.failedReviews = { EXECUTION_FAILED: failed };
	}
	if (withheld > 0) {
		overview.withheldFeedback = { NOTHING_NEW: withheld };
	}
	if (total) {
		overview.workKinds["scm.pull_request"] = total;
	}
	const notMet = Math.floor(results / 3);
	overview.results = { met: results - notMet, notMet, couldNotDetermine: 0, doesNotApply: 0 };
	overview.feedback = {
		delivered: feedback - withheld,
		withheld,
		failed: 0,
		ready: 0,
		rejected: 0,
		replaced: 0,
		unconfirmed: 0,
	};
	const activity: MentoringActivity = { asOf, active: [], turns, days, turnLimit: 8 };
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
	const timing = {
		...practiceReviewTiming,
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
						{ reason: "PRACTICE_PAGES", count: cards, description: "On the practice page" },
					],
				};
	const recent = reviewFeedback
		.filter(
			(row) =>
				row.state === "DELIVERED" &&
				row.item !== null &&
				(row.location === "GITHUB" || (notes > 0 && row.location === "GITLAB")),
		)
		.slice(0, Math.min(2, posted - cards))
		.map((row, index) => ({
			...row,
			deliveredAt: new Date(asOf.getTime() - (index + 1) * 3_600_000),
		}));
	return { overview, activity, usage, timing, scope, locations, recent };
}
