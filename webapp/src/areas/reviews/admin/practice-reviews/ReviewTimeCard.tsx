import { TimerIcon } from "lucide-react";
import type { ReactNode } from "react";

import { cn } from "cn";
import type { ReviewTiming, ServerActivityTiming } from "@/api/types.gen";
import { InfoLines, InfoTip } from "@/components/patterns/content/InfoTip";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import { durationText } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { exactCount, SMALLEST_COUNT, sumText } from "@/lib/small-counts";

import { type CardFigure, FigureCaption, FigureRow } from "./CardFigures";
import { OVERVIEW_TYPE } from "./overview-type-scale";
import type { ReviewListTarget } from "./review-outcomes";
import type { ReviewCountState } from "./review-states";
import {
	REVIEW_STAGES,
	type MeasuredStage,
	type ReviewStage,
	typicalReview,
} from "./review-timing";
import { ReviewListLink } from "./ReviewListLink";

/** The timing once it is in: current, or the previous range's, standing in while this one loads. */
export type ReviewTimingState = PanelState<{ timing: ReviewTiming; stale: boolean }>;

/** The reviews of the range on screen that finished, counted as the overview counts them. */
export interface FinishedInRange {
	state: ReviewCountState;
	/** The Reviews table filtered to exactly the reviews counted. */
	list: ReviewListTarget;
}

export interface ReviewTimeCardProps {
	showCommentTimes?: boolean;
	workspaceSlug: string;
	state: ReviewTimingState;
	/** The range by name, the part's caption: "Last 30 days". */
	label: string;
	/** What the time was measured over: "in the last 30 days". */
	during: string;
	/** The finished reviews of the range, the first of the part's figures; absent, not shown. */
	finished?: FinishedInRange;
}

/**
 * The right part of the Queue card, under the range's name: how long a typical review took, the
 * median of whole reviews, from the moment on the work that started each, or its request, until its
 * comment was posted on the work, and under it the same time as one bar split into the stages a
 * review's trace names, Until asked, Queue, Preparation, Execution and To developer, with the
 * unsplit Run of older reviews where the range has some, each as wide as its share of the reviews'
 * total time, with a legend of that share of the median, so the parts add up to it. Then how many
 * reviews of the range finished, opening them. Where no time to a comment on the work was measured, as in a
 * course whose feedback goes to the practice pages or posts nothing on the work, the part says so and
 * measures to the end of the review instead. A missing time is not a missing event: comments may
 * still have been delivered, and reviews may still have finished. What each figure means is in the
 * (i) beside the caption.
 */
export function ReviewTimeCard(props: ReviewTimeCardProps) {
	return <TimeCard {...props} />;
}

interface ServerReviewTimeCardProps {
	state: PanelState<{ timing: ServerActivityTiming }>;
	label: string;
	during: string;
}

export function ServerReviewTimeCard(props: ServerReviewTimeCardProps) {
	return <TimeCard {...props} scope="server" />;
}

function TimeCard(props: ReviewTimeCardProps | (ServerReviewTimeCardProps & { scope: "server" })) {
	const { state, label, during } = props;
	const server = "scope" in props;
	const showCommentTimes = server || props.showCommentTimes !== false;
	let body: ReactNode;
	if (state.status === "error") {
		body = (
			<QueryErrorAlert
				error={state.error}
				title="We could not load the review time"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	} else if (state.status === "loading") {
		body = (
			<div aria-busy="true" className="flex flex-col gap-3">
				<span className="sr-only">Loading the review time…</span>
				<Skeleton className="h-6 w-16" />
				<Skeleton className="h-4 w-full" />
			</div>
		);
	} else if (server && props.state.status === "ready") {
		body = <ServerTimeFigures timing={props.state.timing} during={during} />;
	} else if (!server && props.state.status === "ready") {
		body = (
			<div
				aria-busy={props.state.stale || undefined}
				className="flex flex-col gap-3"
				data-stale={props.state.stale}
			>
				<TimeFigures
					timing={props.state.timing}
					during={during}
					showCommentTimes={showCommentTimes}
				/>
			</div>
		);
	}
	const timing = !server && props.state.status === "ready" ? props.state.timing : undefined;
	return (
		<div role="region" aria-label="Review time" className="flex flex-col gap-3">
			<FigureCaption
				icon={TimerIcon}
				info={
					<InfoTip label="About review time">
						<InfoLines lines={server ? SERVER_TIME_INFO : timeInfo(timing, showCommentTimes)} />
					</InfoTip>
				}
			>
				{label}
			</FigureCaption>
			{body}
			{!server && <RangeFigures workspaceSlug={props.workspaceSlug} finished={props.finished} />}
		</div>
	);
}

const SERVER_TIME_INFO = [
	{
		term: "Median",
		text: "From submission to the end of the attempt, for operational reviews that completed on the first attempt.",
	},
	{
		term: "Stages",
		text: "Each span shows its share of total measured time, applied to the median.",
	},
];

function ServerTimeFigures({ timing, during }: { timing: ServerActivityTiming; during: string }) {
	const median = timing.medianSeconds;
	if (median == null) {
		return (
			<p className={OVERVIEW_TYPE.empty}>
				{timing.samples === null
					? "Review time is not shown for this range."
					: `No measured review time ${during}.`}
			</p>
		);
	}
	const shares: Partial<Record<ReviewStage, number | null>> = {
		queue: timing.queueShare,
		preparation: timing.preparationShare,
		execution: timing.executionShare,
	};
	const stages = REVIEW_STAGES.flatMap((def) => {
		const share = shares[def.key];
		return share == null ? [] : [{ def, share, seconds: share * median }];
	});
	return (
		<>
			<MedianTime seconds={median}>median, submission to end of attempt</MedianTime>
			<StageBar stages={stages} />
			{stages.length === 0 && <p className={OVERVIEW_TYPE.empty}>Stage times are unavailable.</p>}
		</>
	);
}

/**
 * The card's (i), one short line a term: what the figure is, each stage, then the finished reviews
 * of the range. A count the Reviews list cannot open, such as reviews finished after the merge, is not
 * shown at all. The median names which comments it times; what a stage leaves out is in the docs.
 */
function timeInfo(timing: ReviewTiming | undefined, showCommentTimes: boolean) {
	const typical = timing === undefined ? undefined : typicalReview(timing);
	let median =
		"of whole reviews, from what started each to its first comment posted on the work. The median excludes comments that an admin approved.";
	if (typical?.until === "end") {
		median =
			timing?.total.count === null
				? `of whole reviews, from what started each to the end of the review. Time to a comment would reveal timing from fewer than ${SMALLEST_COUNT} reviews.`
				: "of whole reviews, from what started each to the end of the review, as no time to a comment posted on the work was measured.";
	}
	if (!showCommentTimes) {
		median = "of whole reviews, from what started each to the end of the review.";
	}
	// A stage only some ranges have, the unsplit run of older reviews, is explained where it shows.
	const shown = new Set(typical?.stages.map((stage) => stage.def.key));
	return [
		{
			term: "Median",
			text: median,
		},
		{
			term: "Stages",
			text: "split that median by each stage's share of the total time of the reviews measured. They add up to the median, but are not each stage's own median.",
		},
		...(typical?.until === "comment" && timing?.finishedSharesUnavailable === "WITHHELD"
			? [
					{
						term: "Review completion",
						text: `The breakdown to review completion includes a group with fewer than ${SMALLEST_COUNT} reviews.`,
					},
				]
			: []),
		...REVIEW_STAGES.filter(
			(stage) =>
				(showCommentTimes || stage.key !== "delivery") &&
				(stage.optional !== true || shown.has(stage.key)),
		).map((stage) => ({ term: stage.label, text: stage.text })),
		{
			term: "Finished",
			text: "counts the reviews created in the range that completed, failed or timed out.",
		},
	];
}

/**
 * Each stage's shade of the bar: one quiet tone in four strengths, neighbours apart, so the bar is
 * calm in both themes and the gap between two parts still shows where one ends.
 */
const STAGE_SHADES: Record<ReviewStage, string> = {
	asked: "bg-muted-foreground/30",
	queue: "bg-muted-foreground/60",
	preparation: "bg-muted-foreground/40",
	execution: "bg-muted-foreground",
	run: "bg-muted-foreground/70",
	delivery: "bg-muted-foreground/45",
};

/**
 * The typical review as one bar, each stage as wide as its part of the median, then a legend of each
 * stage's label and time. A stage with no time takes no room in the bar, but keeps its place in the
 * legend, so the stages are always named; the unsplit Run only where the range has some.
 */
function StageBar({ stages }: { stages: MeasuredStage[] }) {
	if (stages.length === 0) {
		return null;
	}
	return (
		<div className="flex flex-col gap-2">
			<div aria-hidden className="flex h-2 w-full gap-0.5 overflow-hidden rounded-full">
				{stages
					.filter((stage) => stage.share > 0)
					.map((stage) => (
						<span
							key={stage.def.key}
							data-stage={stage.def.key}
							className={cn("h-full min-w-1 grow-(--share) basis-0", STAGE_SHADES[stage.def.key])}
							style={{ "--share": stage.share }}
						/>
					))}
			</div>
			<ol
				aria-label="Where the time went"
				className={cn("flex flex-wrap items-center gap-x-4 gap-y-1", OVERVIEW_TYPE.label)}
			>
				{stages.map((stage) => (
					<li key={stage.def.key} className="inline-flex items-center gap-1.5 whitespace-nowrap">
						<span
							aria-hidden
							className={cn("size-2 shrink-0 rounded-full", STAGE_SHADES[stage.def.key])}
						/>
						<span>{stage.def.label}</span>
						<span className={stage.seconds > 0 ? OVERVIEW_TYPE.value : OVERVIEW_TYPE.none}>
							{durationText(stage.seconds)}
						</span>
					</li>
				))}
			</ol>
		</div>
	);
}

function MedianTime({ seconds, children }: { seconds: number; children: ReactNode }) {
	return (
		<p className="flex flex-wrap items-baseline gap-x-1.5">
			<span className={OVERVIEW_TYPE.hero}>{durationText(seconds)}</span>
			<span className={OVERVIEW_TYPE.heroNoun}>{children}</span>
		</p>
	);
}

const SHARES_UNAVAILABLE_TEXT = {
	WITHHELD: `The stage breakdown includes a group with fewer than ${SMALLEST_COUNT} reviews.`,
	RETRIED: "The stage times are unavailable because reviews were retried.",
	NO_MEASURED_TIME: "There is no measured stage time to split.",
} satisfies Record<NonNullable<ReviewTiming["totalSharesUnavailable"]>, string>;

function TimeFigures({
	timing,
	during,
	showCommentTimes,
}: {
	timing: ReviewTiming;
	during: string;
	showCommentTimes: boolean;
}) {
	const typical = typicalReview(timing);
	if (typical === undefined) {
		const withheld = timing.total.count === null || timing.finished.count === null;
		return (
			<p className={OVERVIEW_TYPE.empty}>
				{withheld
					? "Review time is not shown for this range."
					: `No measured review time ${during}.`}
			</p>
		);
	}
	const sharesUnavailable =
		typical.until === "comment" ? timing.totalSharesUnavailable : timing.finishedSharesUnavailable;
	return (
		<div className="flex flex-col gap-3">
			{showCommentTimes && typical.until === "end" && (
				<p className={OVERVIEW_TYPE.empty}>
					{timing.total.count === null
						? "Time to a comment on the work is not shown for this range."
						: `No measured time to a comment on the work ${during}.`}
				</p>
			)}
			<MedianTime seconds={typical.timing.medianSeconds}>
				{typical.until === "comment"
					? "median, start to comment"
					: "median, start to end of review"}
			</MedianTime>
			<StageBar stages={typical.stages} />
			{typical.stages.length === 0 && (
				<p className={OVERVIEW_TYPE.empty}>
					{SHARES_UNAVAILABLE_TEXT[sharesUnavailable ?? "NO_MEASURED_TIME"]}
				</p>
			)}
		</div>
	);
}

function RangeFigures({
	workspaceSlug,
	finished,
}: {
	workspaceSlug: string;
	finished: FinishedInRange | undefined;
}) {
	const figures: CardFigure[] = [];
	if (finished) {
		figures.push(finishedFigure(workspaceSlug, finished));
	}
	const stale = finished?.state.status === "ready" && finished.state.stale;
	return (
		<div data-stale={stale}>
			<FigureRow label="Review time figures" figures={figures} />
		</div>
	);
}

/** How many reviews of the range finished, opening the reviews counted. */
function finishedFigure(workspaceSlug: string, { state, list }: FinishedInRange): CardFigure {
	let value: ReactNode;
	let term = "finished";
	if (state.status === "error") {
		value = null;
		term = "Finished reviews could not be loaded";
	} else if (state.status === "loading") {
		value = <Skeleton className="h-5 w-8" />;
	} else {
		value = sumText(state.total);
		if (state.total?.count === 0 && state.total.missing > 0) {
			value = null;
			term = "Finished reviews not shown";
		}
	}
	const counted =
		state.status === "ready" && (exactCount(state.total) ?? state.total?.count ?? 0) > 0;
	return {
		key: "finished",
		term,
		value,
		none: !counted,
		link: counted
			? {
					render: <ReviewListLink workspaceSlug={workspaceSlug} destination={list} />,
				}
			: undefined,
	};
}
