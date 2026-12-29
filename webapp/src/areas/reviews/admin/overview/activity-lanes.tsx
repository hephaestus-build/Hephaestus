import {
	BlocksIcon,
	ClockIcon,
	CoinsIcon,
	FlaskConicalIcon,
	MessageCircleIcon,
	MessageSquareTextIcon,
	MessagesSquareIcon,
	ScanSearchIcon,
	UsersIcon,
	WorkflowIcon,
} from "lucide-react";
import type { ComponentProps, ReactNode } from "react";

import type { ReviewBucket, ReviewOverview, WorkspaceRunDay } from "@/api/types.gen";
import type {
	OutcomeScope,
	ReviewListTarget,
} from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import { DELIVERY_STATE_DEFS } from "@/areas/reviews/vocabulary/delivery-state-defs";
import { FEEDBACK_LOCATION_DEFS } from "@/areas/reviews/vocabulary/feedback-location-defs";
import { WITHHOLDING_REASON_DEFS } from "@/areas/reviews/vocabulary/withholding-defs";
import type {
	DayLane,
	LaneBar,
	LaneSelection,
	LaneTone,
} from "@/components/patterns/metrics/DayLanes";
import { definitionFor } from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import {
	OWN_REVIEW_STATUS_DEFS,
	reviewStopReasonSentence,
} from "@/components/practice-vocabulary/review-status-defs";
import { durationText, formatUtcDayRange } from "@/lib/dates";
import { isKnownItemKind, itemKindIcon, itemKindNoun } from "@/lib/item-kinds";
import { formatCostUsd } from "@/lib/money";
import { formatCompactNumber, formatNumber } from "@/lib/numbers";
import type { ProviderType } from "@/lib/provider/provider-terms";

import { resourcePurpose as group } from "@/lib/resource-groups";
import { RUN_FAILURES } from "./failures";
import {
	changeOf,
	LaneHeader as Header,
	LaneReading,
	type ReadingPart,
	ReadingNotes,
} from "./LaneReading";
import {
	earlierCounts,
	modelCalls,
	type OverviewPeriod,
	reviewsAt,
	runDays,
	selectedBuckets,
	selectedSearch,
	selectedSpan,
	type StageKey,
	stageCounts,
	stageTotal,
	within,
} from "./overview-period";
import {
	charges,
	cost,
	elapsed,
	groups,
	measuredTokens,
	modelShares,
	tokenShares,
} from "./resource-figures";
import { runSlots } from "./run-outcomes";

export function mentoringRuns(period: OverviewPeriod) {
	return runDays(period).filter(
		({ operation }) => operation === "FEEDBACK" || operation === "TURN",
	);
}

export const runs = (rows: readonly WorkspaceRunDay[], operation?: string) =>
	rows
		.filter((row) => operation === undefined || row.operation === operation)
		.reduce((total, { amount }) => total + amount, 0);

/** The header beside the bars, and the same without links for the button of a phone. */
function head({ icon, link, ...rest }: ComponentProps<typeof Header>) {
	return { header: <Header icon={icon} link={link} {...rest} />, brief: <Header {...rest} /> };
}

interface ActivityLanesInput {
	workspaceSlug: string;
	period: OverviewPeriod;
	previous?: OverviewPeriod;
	previousName: string;
	scope: OutcomeScope;
	provider?: ProviderType;
	/** Too few reviews to set one day against another. */
	few: boolean;
	/** The days to count. Absent for the whole period, the only view with a change and its people. */
	view?: LaneSelection;
}

/** One meaning per colour in every lane: green is a met result, and red is work that went wrong. */
const TONES: Record<StageKey, Record<string, LaneTone>> = {
	reviews: {
		COMPLETE: "ink",
		PARTIAL: "ink",
		FAILED: "failure",
		CANCELLED: "quiet",
		RUNNING: "quiet",
		QUEUED: "quiet",
	},
	results: {
		MET: "success",
		NOT_MET: "attention",
		DOES_NOT_APPLY: "quiet",
		COULD_NOT_DETERMINE: "quiet",
	},
	feedback: {
		DELIVERED: "ink",
		READY: "quiet",
		UNCONFIRMED: "failure",
		WITHHELD: "quiet",
		REJECTED: "quiet",
		REPLACED: "quiet",
		FAILED: "failure",
	},
};

const definitions = {
	reviews: OWN_REVIEW_STATUS_DEFS,
	results: OUTCOME_DEFS,
	feedback: DELIVERY_STATE_DEFS,
} as const;

/** One lane for each measure that the period has, with the figures of the days in view. */
export function activityLanes({
	workspaceSlug,
	period,
	previous,
	previousName,
	scope,
	provider,
	few,
	view,
}: ActivityLanesInput) {
	const { overview, activity, usage } = period;
	const days = runDays(period);
	const models = modelCalls(period);
	const earlier = few ? undefined : earlierCounts(period, previous, reviewsAt);
	const whole = view === undefined;
	const buckets = selectedBuckets(overview, view);
	const span = selectedSpan(overview, view);
	const search = selectedSearch(overview, scope, view);
	const each = <T,>(read: (index: number) => T) => overview.buckets.map((_, index) => read(index));
	const spanAt = (index: number) => selectedSpan(overview, { from: index, to: index });

	const stage = (
		key: StageKey,
		icon: typeof WorkflowIcon,
		label: string,
		extra?: ReactNode,
	): DayLane | undefined => {
		const total = stageTotal(buckets, key);
		const before = previous && stageTotal(previous.overview.buckets, key);
		if (stageTotal(overview.buckets, key) === 0) {
			return undefined;
		}
		const counts = stageCounts(buckets, key);
		const parts = Object.keys(TONES[key]).flatMap((code): ReadingPart[] => {
			const count = counts[code] ?? 0;
			const def = definitionFor(definitions[key], code);
			return count === 0
				? []
				: [
						{
							key: code,
							value: formatNumber(count),
							label: def.label.toLowerCase(),
							tone: TONES[key][code],
							target: targetOf(key, code, search),
							hint: whole ? reasonsOf(overview, key, code) : undefined,
						},
					];
		});
		const lane: DayLane = {
			key,
			anchor: key,
			lead: key === "reviews",
			...head({
				lead: key === "reviews",
				icon,
				label,
				link: <ReviewListLink workspaceSlug={workspaceSlug} destination={{ list: key, search }} />,
				value: total === null ? "Not shown" : formatNumber(total),
				change:
					whole && total !== null ? changeOf(total, before ?? undefined, previousName) : undefined,
			}),
			reading: (
				<LaneReading label={label} parts={parts} workspaceSlug={workspaceSlug}>
					{extra}
				</LaneReading>
			),
			bars: overview.buckets.map((bucket) => stageBar(bucket, key)),
			previous: key === "reviews" ? earlier?.counts : undefined,
		};
		return lane;
	};

	const kinds = Object.entries(stageCounts(buckets, "workKinds"))
		.filter(([, count]) => count > 0)
		.sort(([, a], [, b]) => b - a)
		.map(([kind, count]): ReadingPart => ({
			key: kind,
			value: formatNumber(count),
			label: itemKindNoun(kind, count, provider),
			icon: itemKindIcon(kind),
			target: isKnownItemKind(kind)
				? { list: "reviews", search: { ...search, itemKind: kind } }
				: undefined,
		}));
	const places = (state: "DELIVERED" | "WITHHELD") => {
		const rows = state === "DELIVERED" ? period.delivered : period.withheld;
		return (whole ? (rows ?? []) : [])
			.filter(({ count }) => count > 0)
			.map(({ reason, count }): ReadingPart => {
				const location = LOCATIONS.find((name) => name === reason);
				const def = definitionFor(FEEDBACK_LOCATION_DEFS, reason);
				return {
					key: reason,
					value: formatNumber(count),
					label:
						(state === "WITHHELD" ? "withheld " : "") +
						(reason === "PRACTICE_PAGES" ? "in Hephaestus" : def.label.replace("On", "on")),
					icon: def.icon,
					target: location && {
						list: "feedback",
						search: { ...search, state: [state], location },
					},
				};
			});
	};

	const comment = whole ? period.timing?.total : undefined;
	const mentoring = mentoringRuns(period);
	const runLane = (): DayLane | undefined => {
		if (mentoring.length === 0) {
			return undefined;
		}
		const rows = within(mentoring, span);
		const before = previous?.activity && mentoringRuns(previous);
		return {
			key: "mentoring",
			anchor: "mentoring",
			...head({
				icon: MessagesSquareIcon,
				label: "Mentoring runs",
				value: formatNumber(runs(rows)),
				change: whole ? changeOf(runs(rows), before && runs(before), previousName) : undefined,
			}),
			reading: (
				<LaneReading label="Mentoring runs" workspaceSlug={workspaceSlug} parts={runParts(rows)}>
					<ReadingNotes
						workspaceSlug={workspaceSlug}
						parts={[
							{
								key: "reviews",
								value: formatNumber(runs(rows, "FEEDBACK")),
								label: "after a review",
								icon: WorkflowIcon,
							},
							{
								key: "messages",
								value: formatNumber(runs(rows, "TURN")),
								label: "from a message",
								icon: MessageCircleIcon,
							},
							...(whole && activity && activity.knownParticipants > 0
								? [
										{
											key: "people",
											value: formatNumber(activity.knownParticipants),
											label: activity.knownParticipants === 1 ? "person" : "people",
											icon: UsersIcon,
										},
									]
								: []),
						].filter(({ value }) => value !== "0")}
					/>
				</LaneReading>
			),
			bars: each((index) => runBar(within(mentoring, spanAt(index)))),
		};
	};

	const testLane = (): DayLane | undefined => {
		const all = days.filter(({ operation }) => operation === "CALIBRATION");
		if (all.length === 0) {
			return undefined;
		}
		const rows = within(all, span);
		const calibration = activity?.calibration;
		const coverage: ReadingPart[] =
			whole && calibration
				? [
						["practices", calibration.practices, "practice tested", "practices tested"] as const,
						["versions", calibration.versions, "practice version", "practice versions"] as const,
						["cases", calibration.savedCases, "saved case", "saved cases"] as const,
					]
						.filter(([, count]) => count > 0)
						.map(([key, count, one, many]) => ({
							key,
							value: formatNumber(count),
							label: count === 1 ? one : many,
						}))
				: [];
		return {
			key: "calibration",
			...head({
				icon: FlaskConicalIcon,
				label: "Calibration tests",
				value: formatNumber(runs(rows)),
			}),
			reading: (
				<LaneReading label="Calibration tests" workspaceSlug={workspaceSlug} parts={runParts(rows)}>
					<ReadingNotes workspaceSlug={workspaceSlug} parts={coverage} />
				</LaneReading>
			),
			bars: each((index) => runBar(within(all, spanAt(index)))),
		};
	};

	const calls = within(models, span);
	const spent = charges(calls);
	const unmeasured = models.some((row) => row.unmeasured > 0);
	const priorCosts =
		previous?.usage && !unmeasured && !previous.usage.models.some((row) => row.unmeasured > 0)
			? charges(previous.usage.models)
			: undefined;
	const costLanes = (): DayLane[] => {
		if (models.length === 0) {
			return [];
		}
		const tokens = measuredTokens(calls);
		const reasoning = calls.reduce((n, row) => n + row.reasoningTokens, 0);
		const read = calls.reduce((n, row) => n + row.cacheReadTokens, 0);
		const input = calls.reduce(
			(n, row) => n + row.inputTokens + row.cacheReadTokens + row.cacheWriteTokens,
			0,
		);
		return [
			{
				key: "spend",
				anchor: "resources",
				...head({
					icon: CoinsIcon,
					label: "AI spend",
					value: calls.length === 0 ? formatCostUsd(0) : cost(calls),
					change: whole ? changeOf(spent, priorCosts, previousName, formatCostUsd) : undefined,
				}),
				reading: (
					<LaneReading
						label="AI spend"
						workspaceSlug={workspaceSlug}
						parts={byUse(calls, (rows) => cost(rows))}
					>
						<ReadingNotes
							workspaceSlug={workspaceSlug}
							parts={modelShares(calls).map(({ name, value }) => ({
								key: name,
								value,
								label: name,
							}))}
						/>
						{whole && (
							<span className="text-xs text-muted-foreground">
								Spent {formatUtcDayRange(overview.from, new Date(overview.to.getTime() - 1))}
								{usage?.partialHistory === true && ". Earlier usage may have expired."}
							</span>
						)}
					</LaneReading>
				),
				bars: each((index) => {
					const rows = within(models, spanAt(index));
					return { count: rows.some((row) => row.unmeasured > 0) ? null : charges(rows) };
				}),
			},
			{
				key: "tokens",
				...head({
					icon: BlocksIcon,
					label: "Tokens",
					value: tokens === null ? "Unavailable" : formatCompactNumber(tokens),
				}),
				reading: (
					<LaneReading
						label="Tokens"
						workspaceSlug={workspaceSlug}
						parts={
							tokens === null || input === 0
								? []
								: [
										{
											key: "cache",
											value: `${Math.round((100 * read) / input)}%`,
											label: "of the input came from the cache",
										},
									]
						}
					>
						{tokens !== null && tokens > 0 && (
							<ReadingNotes
								workspaceSlug={workspaceSlug}
								parts={tokenShares(calls).map(({ name, amount }) => ({
									key: name,
									value: formatCompactNumber(amount),
									label:
										name === "Output" && reasoning > 0
											? `output, ${formatCompactNumber(reasoning)} of it reasoning`
											: name.toLowerCase(),
								}))}
							/>
						)}
					</LaneReading>
				),
				bars: each((index) => ({ count: measuredTokens(within(models, spanAt(index))) })),
			},
		];
	};
	const timeLane = (): DayLane | undefined => {
		if (!days.some((row) => row.elapsed !== undefined)) {
			return undefined;
		}
		const rows = within(days, span);
		const waited = rows.reduce((n, row) => n + (row.waiting ?? 0), 0);
		return {
			key: "time",
			anchor: models.length === 0 ? "resources" : undefined,
			...head({
				icon: ClockIcon,
				label: "Run time",
				value: durationText(elapsed(rows)),
				change: whole
					? changeOf(
							elapsed(rows),
							previous?.activity && elapsed(previous.activity.days),
							previousName,
							durationText,
						)
					: undefined,
			}),
			reading: (
				<LaneReading
					label="Run time"
					workspaceSlug={workspaceSlug}
					parts={byUse(rows, (items) => durationText(elapsed(items)))}
				>
					{waited > 0 && (
						<span className="text-xs text-muted-foreground">
							{durationText(waited)} of waiting before the runs
						</span>
					)}
				</LaneReading>
			),
			bars: each((index) => {
				const own = within(days, spanAt(index));
				return {
					count:
						own.length > 0 && own.every((row) => row.elapsed === undefined) ? null : elapsed(own),
				};
			}),
		};
	};

	const work = [
		stage(
			"reviews",
			WorkflowIcon,
			"Reviews",
			<>
				<ReadingNotes parts={kinds} workspaceSlug={workspaceSlug} />
				{earlier && whole && (
					<span className="inline-flex items-center gap-1.5 text-xs text-muted-foreground">
						<span aria-hidden className="w-3.5 border-t-2 border-muted-foreground" />
						{earlier.label}
					</span>
				)}
			</>,
		),
		stage(
			"results",
			ScanSearchIcon,
			"Results",
			<ReadingNotes
				workspaceSlug={workspaceSlug}
				parts={
					whole && (overview.resultsMarkedIncorrect ?? 0) > 0
						? [
								{
									key: "incorrect",
									value: formatNumber(overview.resultsMarkedIncorrect ?? 0),
									label: "marked incorrect",
									target: { list: "results", search: { ...search, markedIncorrect: true } },
								},
							]
						: []
				}
			/>,
		),
		stage(
			"feedback",
			MessageSquareTextIcon,
			"Review feedback",
			<>
				<ReadingNotes parts={places("DELIVERED")} workspaceSlug={workspaceSlug} />
				<ReadingNotes parts={places("WITHHELD")} workspaceSlug={workspaceSlug} />
				{comment?.medianSeconds != null && (
					<span className="text-xs text-muted-foreground">
						Time to first comment: {durationText(comment.medianSeconds)} median
						{comment.p90Seconds != null && `, usually under ${durationText(comment.p90Seconds)}`}
					</span>
				)}
			</>,
		),
		runLane(),
		testLane(),
	].filter((lane) => lane !== undefined);
	const resources = [...costLanes(), timeLane()].filter((lane) => lane !== undefined);
	return [...named("Work", work), ...named("Resources", resources)];
}

const named = (heading: string, lanes: DayLane[]) =>
	lanes.map((lane, index) => (index === 0 ? { ...lane, group: heading } : lane));

/** The most frequent recorded reasons behind a count, in the words that own them. */
function reasonsOf(
	{ failedReviews, failedFeedback, withheldFeedback }: ReviewOverview,
	key: StageKey,
	code: string,
) {
	const reasons: Record<string, Record<string, number>> = {
		"reviews.FAILED": failedReviews,
		"feedback.FAILED": failedFeedback,
		"feedback.WITHHELD": withheldFeedback,
	};
	const rows = Object.entries(reasons[`${key}.${code}`] ?? {}).sort(([, a], [, b]) => b - a);
	return rows.length === 0
		? undefined
		: rows.slice(0, 3).map(([reason, count]) => (
				<span className="block" key={reason}>
					{formatNumber(count)} ·{" "}
					{key === "reviews"
						? reviewStopReasonSentence(reason)
						: definitionFor(WITHHOLDING_REASON_DEFS, reason, "No reason recorded.")}
				</span>
			));
}

const LOCATIONS = ["GITHUB", "GITLAB", "OTHER_WORK", "CONVERSATION", "PRACTICE_PAGES"] as const;

function targetOf(
	stage: StageKey,
	code: string,
	search: ReturnType<typeof selectedSearch>,
): ReviewListTarget | undefined {
	switch (stage) {
		case "reviews": {
			const status = REVIEW_CODES.find((name) => name === code);
			return status && { list: "reviews", search: { ...search, status: [status] } };
		}
		case "results": {
			const outcome = RESULT_CODES.find((name) => name === code);
			return outcome && { list: "results", search: { ...search, outcome: [outcome] } };
		}
		case "feedback": {
			const state = FEEDBACK_CODES.find((name) => name === code);
			return state && { list: "feedback", search: { ...search, state: [state] } };
		}
	}
}
const REVIEW_CODES = ["QUEUED", "RUNNING", "COMPLETE", "PARTIAL", "FAILED", "CANCELLED"] as const;
const RESULT_CODES = ["MET", "NOT_MET", "DOES_NOT_APPLY", "COULD_NOT_DETERMINE"] as const;
const FEEDBACK_CODES = [
	"READY",
	"DELIVERED",
	"UNCONFIRMED",
	"WITHHELD",
	"REJECTED",
	"REPLACED",
	"FAILED",
] as const;

function stageBar(bucket: ReviewBucket, key: StageKey): LaneBar {
	const counts = bucket.breakdown?.[key];
	return {
		count: bucket[key],
		segments:
			counts &&
			Object.entries(TONES[key]).map(([code, tone]) => ({
				key: code,
				count: counts[code] ?? 0,
				tone,
			})),
	};
}

function runBar(rows: readonly WorkspaceRunDay[]): LaneBar {
	const amount = (match: (row: WorkspaceRunDay) => boolean) =>
		rows.filter(match).reduce((total, row) => total + row.amount, 0);
	const failed = amount(({ outcome }) => outcome !== undefined && RUN_FAILURES.has(outcome));
	const done = amount(({ outcome }) => outcome === "COMPLETED" || outcome === "HANDED_OFF");
	const count = amount(() => true);
	return {
		count,
		segments: [
			{ key: "done", count: done, tone: "ink" },
			{ key: "failed", count: failed, tone: "failure" },
			{ key: "other", count: count - done - failed, tone: "quiet" },
		],
	};
}

function runTone(outcome: string): LaneTone {
	if (RUN_FAILURES.has(outcome)) {
		return "failure";
	}
	return outcome === "COMPLETED" ? "ink" : "quiet";
}

function runParts(rows: WorkspaceRunDay[]): ReadingPart[] {
	return runSlots(rows)
		.filter(({ count }) => count > 0)
		.map(({ key, count, label }) => ({
			key,
			value: formatNumber(count),
			label,
			tone: runTone(key),
		}));
}

function byUse<T extends { operation: string }>(
	rows: readonly T[],
	format: (rows: T[]) => string,
): ReadingPart[] {
	return groups.flatMap((name) => {
		const own = rows.filter(({ operation }) => group(operation) === name);
		return own.length === 0 ? [] : [{ key: name, value: format(own), label: name.toLowerCase() }];
	});
}
