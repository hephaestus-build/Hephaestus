import type { ReviewOverview } from "@/api/types.gen";
import {
	scopeSearch,
	type OutcomeScope,
	type ReviewListTarget,
} from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import type { LaneSelection } from "@/components/patterns/metrics/DayLanes";
import { formatCostUsd } from "@/lib/money";
import { formatNumber } from "@/lib/numbers";

import {
	intervalLabels,
	modelCalls,
	type OverviewPeriod,
	selectedSpan,
	stageTotal,
	within,
} from "./overview-period";

export interface NewsItem {
	key: string;
	/** Something to repair, which leads and takes the warning icon. */
	problem: boolean;
	text: string;
	/** The days that the sentence is about. Pressing the proof selects them. */
	days?: LaneSelection;
	/** The records that the sentence counts. */
	records?: ReviewListTarget;
}

interface NewsInput {
	current: OverviewPeriod;
	previous?: OverviewPeriod;
	/** "the previous 30 days" */
	previousName: string;
	scope: OutcomeScope;
}

const sum = (values: readonly number[]) => values.reduce((total, value) => total + value, 0);

function perInterval(overview: ReviewOverview, stage: "reviews" | "feedback", key: string) {
	return overview.buckets.map((bucket) => bucket.breakdown?.[stage]?.[key] ?? 0);
}

function daysOf(counts: readonly number[]): LaneSelection | undefined {
	const from = counts.findIndex((count) => count > 0);
	const fromEnd = [...counts].reverse().findIndex((count) => count > 0);
	return from === -1 ? undefined : { from, to: counts.length - 1 - fromEnd };
}

function failedFeedback({ current: { overview }, scope }: NewsInput): NewsItem | undefined {
	const counts = perInterval(overview, "feedback", "FAILED");
	const failed = sum(counts);
	const days = daysOf(counts);
	if (failed === 0 || !days || failed !== overview.feedback?.failed) {
		return undefined;
	}
	const start = intervalLabels(overview)[days.from] ?? "";
	const since = overview.bucket === "DAY" ? `, ${failed === 1 ? "" : "the first "}on ${start}` : "";
	return {
		key: "failed-feedback",
		problem: true,
		text: `${formatNumber(failed)} ${failed === 1 ? "piece" : "pieces"} of feedback could not be delivered${since}.`,
		days,
		records: { list: "feedback", search: { ...scopeSearch(scope), state: ["FAILED"] } },
	};
}

/** Worth a sentence from three failures that are a twentieth of the reviews, or that fell on one day. */
function failedReviews({ current: { overview }, scope }: NewsInput): NewsItem | undefined {
	const counts = perInterval(overview, "reviews", "FAILED");
	const failed = sum(counts);
	const total = stageTotal(overview.buckets, "reviews");
	const days = daysOf(counts);
	if (total === null || !days || failed < 3 || failed !== overview.reviews.failed) {
		return undefined;
	}
	const most = Math.max(...counts);
	const worst = counts.indexOf(most);
	const oneDay = overview.bucket === "DAY" && most * 2 > failed;
	if (!oneDay && failed / total < 0.05) {
		return undefined;
	}
	const share = `${formatNumber(failed)} of ${formatNumber(total)} reviews failed`;
	const day = intervalLabels(overview)[worst] ?? "";
	const where = most === failed ? `, all on ${day}` : `, ${formatNumber(most)} of them on ${day}`;
	return {
		key: "failed-reviews",
		problem: true,
		text: oneDay ? `${share}${where}.` : `${share}.`,
		days: oneDay ? { from: worst, to: worst } : days,
		records: { list: "reviews", search: { ...scopeSearch(scope), status: ["FAILED"] } },
	};
}

/** A single practice accounts for more than half of all Not met results. */
function notMetPractice({ current: { overview }, scope }: NewsInput): NewsItem | undefined {
	const total = overview.results?.notMet;
	if (total == null) {
		return undefined;
	}
	const practice = overview.practices.find(({ results }) => (results?.notMet ?? 0) > total / 2);
	const count = practice?.results?.notMet;
	if (!practice || count == null || count < 3 || count > total) {
		return undefined;
	}
	return {
		key: "not-met-practice",
		problem: false,
		text: `“${practice.practiceName}” accounts for ${formatNumber(count)} of ${formatNumber(total)} results marked “Not met”.`,
		records: {
			list: "results",
			search: {
				...scopeSearch(scope),
				practiceSlug: [practice.practiceSlug],
				outcome: ["NOT_MET"],
			},
		},
	};
}

/** At least three more unclear results, twice as many as before and at least 5% of all results. */
function undecidedPractice({
	current,
	previous,
	previousName,
	scope,
}: NewsInput): NewsItem | undefined {
	const total = stageTotal(current.overview.buckets, "results");
	if (!previous || total === null || total === 0) {
		return undefined;
	}
	const prior = new Map(previous.overview.practices.map((row) => [row.practiceSlug, row]));
	const open = current.overview.practices
		.flatMap((practice) => {
			const now = practice.results?.couldNotDetermine;
			const earlier = prior.get(practice.practiceSlug);
			const before = earlier ? earlier.results?.couldNotDetermine : 0;
			return now != null &&
				before != null &&
				now >= 0.05 * total &&
				now >= 2 * before &&
				now - before >= 3
				? [{ practice, now, before }]
				: [];
		})
		.sort((a, b) => b.now - b.before - (a.now - a.before));
	const [worst] = open;
	if (!worst) {
		return undefined;
	}
	return {
		key: "undecided-practice",
		problem: false,
		text: `Hephaestus recorded ${formatNumber(worst.now)} “Could not determine” results for “${worst.practice.practiceName}”, up from ${formatNumber(worst.before)} in ${previousName}.`,
		records: {
			list: "results",
			search: {
				...scopeSearch(scope),
				practiceSlug: [worst.practice.practiceSlug],
				outcome: ["COULD_NOT_DETERMINE"],
			},
		},
	};
}

/** A fall counts only if it also holds without the last day, which is still open. */
function volume({ current, previous, previousName, scope }: NewsInput): NewsItem | undefined {
	if (!previous) {
		return undefined;
	}
	const now = stageTotal(current.overview.buckets, "reviews");
	const before = stageTotal(previous.overview.buckets, "reviews");
	if (now === null || before === null || before === 0) {
		return undefined;
	}
	const change = now - before;
	const closed = stageTotal(current.overview.buckets.slice(0, -1), "reviews") ?? 0;
	const closedBefore = stageTotal(previous.overview.buckets.slice(0, -1), "reviews") ?? 0;
	if (Math.abs(change) < 5 || Math.abs(change) / before < 0.25) {
		return undefined;
	}
	if (change < 0 && closed >= closedBefore) {
		return undefined;
	}
	return {
		key: "volume",
		problem: false,
		text: `${formatNumber(now)} reviews, ${change > 0 ? "up" : "down"} from ${formatNumber(before)} in ${previousName}.`,
		records: { list: "reviews", search: scopeSearch(scope) },
	};
}

function costlyDay({ current }: NewsInput): NewsItem | undefined {
	const { overview } = current;
	const calls = modelCalls(current);
	if (overview.bucket !== "DAY" || calls.some(({ unmeasured }) => unmeasured > 0)) {
		return undefined;
	}
	const costs = overview.buckets.map((_, index) =>
		sum(
			within(calls, selectedSpan(overview, { from: index, to: index })).map(
				({ confirmedUsd }) => confirmedUsd,
			),
		),
	);
	const total = sum(costs);
	const most = Math.max(0, ...costs);
	if (total < 1 || costs.filter((cost) => cost > 0).length < 5 || most / total < 0.25) {
		return undefined;
	}
	const at = costs.indexOf(most);
	return {
		key: "costly-day",
		problem: false,
		text: `${formatCostUsd(most)} of ${formatCostUsd(total)} was spent on ${intervalLabels(overview)[at] ?? ""}.`,
		days: { from: at, to: at },
	};
}

function silence({ current: { overview } }: NewsInput): NewsItem | undefined {
	if (overview.bucket !== "DAY" || stageTotal(overview.buckets, "reviews") === null) {
		return undefined;
	}
	const quiet = [...overview.buckets].reverse().findIndex(({ reviews }) => (reviews ?? 0) > 0);
	if (quiet < 5) {
		return undefined;
	}
	const at = overview.buckets.length - 1 - quiet;
	return {
		key: "silence",
		problem: false,
		text: `The last review was on ${intervalLabels(overview)[at] ?? ""}.`,
		days: { from: at, to: at },
	};
}

/** In order of what an admin can do about it. */
const RULES = [
	failedFeedback,
	failedReviews,
	notMetPractice,
	undecidedPractice,
	volume,
	costlyDay,
	silence,
];

/**
 * What is worth knowing about a period, in at most two sentences. Each comes from a fixed rule over
 * counts the page also shows, and names the days or the records that prove it. A sentence states what
 * was counted and never why it happened.
 */
export function overviewNews(input: NewsInput): NewsItem[] {
	return RULES.flatMap((rule) => rule(input) ?? []).slice(0, 2);
}
