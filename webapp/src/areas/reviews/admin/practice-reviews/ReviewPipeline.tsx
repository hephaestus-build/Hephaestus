import { type LucideIcon, MessageSquareTextIcon, ScanSearchIcon, WorkflowIcon } from "lucide-react";
import type { ReactNode } from "react";
import { InfoTip } from "@/components/patterns/content/InfoTip";

import { cn } from "cn";
import type { ReviewBucket, ReviewOverview, ReviewStatusCounts } from "@/api/types.gen";
import { BucketBars } from "@/components/patterns/metrics/BucketBars";
import { deltaPhrase } from "@/components/patterns/metrics/time-buckets";
import { REVIEW_STATUS_DEFS } from "@/components/practice-vocabulary/review-status-defs";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import {
	exactCount,
	REVIEW_FIGURE_WITHHELD,
	shownFigure,
	type ShownSum,
	shownSum,
} from "@/lib/small-counts";

import { CardTitleLink } from "./CardTitleLink";
import { OutcomeMix, type OutcomeMixProps } from "./OutcomeMix";
import { OVERVIEW_TYPE } from "./overview-type-scale";
import { percentText, shareOf } from "./review-attention";
import {
	ENDED_REVIEW_STATUSES,
	finishedCount,
	markedIncorrectSlot,
	OUTCOME_LEGEND_LABELS,
	resultSlots,
	type OutcomeScope,
	scopeSearch,
	overviewFeedbackSlots,
	type OutcomeSlot,
	reviewSlots,
	slotsTotal,
} from "./review-outcomes";
import type { OverviewRegionState, PreviousReviewPeriodState } from "./review-states";
import { ReviewListLink } from "./ReviewListLink";

export interface ReviewPipelineProps {
	state: OverviewRegionState;
	/** The period before the range, which each total is set against; failed, there is no comparison. */
	previous: PreviousReviewPeriodState;
	/** That period by name, from the range on screen: "the previous 30 days". */
	previousName: string;
	/** The range as the lists' day filters, so every count opens the rows it counts. */
	scope: OutcomeScope;
	/** The stages to draw, in their order; all three when absent. */
	stages?: readonly StageKey[];
	/** The list's accessible name, so two rows of tiles on a page are told apart. */
	"aria-label"?: string;
	/** A last tile with its own read, such as the failed deliveries, drawn after the stages. */
	lastTile?: ReactNode;
	/** Given, the counts of the stages that link open their lists filtered to the rows counted. */
	workspaceSlug?: string;
}

export type StageKey = "reviews" | "results" | "feedback";

/**
 * Volume is information, not a state, and a practice surface has no tone for that: its accent is
 * kept for what the eye should land on, and the provider tones Activity gives its bars name provider
 * states. Activity's reason for avoiding grey — beside state-coloured bars it reads as disabled —
 * does not arise here, where each tile draws one series alone.
 */
const VOLUME_FILL = "var(--color-muted-foreground)";

export interface StageDef {
	key: StageKey;
	title: string;
	icon: LucideIcon;
	noun: (count: number) => string;
	perBucket: (bucket: ReviewBucket) => number | null;
	/** `null` where the server withholds the stage's whole split. */
	total: (overview: ReviewOverview) => ShownSum | null;
	slots: (overview: ReviewOverview, scope?: OutcomeScope) => OutcomeSlot[];
	flags?: (overview: ReviewOverview, scope: OutcomeScope) => OutcomeMixProps["flags"];
	/** What the stage's figures leave out. */
	note?: string;
}

const isFinished = (slot: OutcomeSlot) =>
	(ENDED_REVIEW_STATUSES as readonly string[]).includes(slot.key);

export const REVIEW_STAGES: readonly StageDef[] = [
	{
		key: "reviews",
		title: "Reviews",
		icon: WorkflowIcon,
		noun: (count) => (count === 1 ? "review" : "reviews"),
		perBucket: (bucket) => bucket.reviews,
		// Every review requested in the range, whether it has finished or not.
		total: ({ reviews }) => slotsTotal(reviewSlots(reviews)),
		slots: ({ reviews }, scope) => reviewSlots(reviews, scope).filter(isFinished),
		// Reviews not finished yet have no outcome to count: they come last in the row, quiet, and
		// the page re-reads while any are there. How many run and wait right now is the queue's.
		flags: ({ reviews }, scope) => ({
			label: OUTCOME_LEGEND_LABELS.openReviews,
			slots: [openReviewsSlot(reviews, scope)],
		}),
	},
	{
		key: "results",
		title: "Results",
		icon: ScanSearchIcon,
		noun: (count) => (count === 1 ? "result" : "results"),
		perBucket: (bucket) => bucket.results,
		note: "Results from personal reviews stay private and are not counted.",
		total: ({ results }) => results && slotsTotal(resultSlots(results)),
		slots: ({ results }, scope) =>
			results
				? resultSlots(results, scope).map((slot) => ({
						...slot,
						label: slot.def.label.toLowerCase(),
					}))
				: [],
		flags: ({ results, resultsMarkedIncorrect }, scope) =>
			results
				? {
						label: OUTCOME_LEGEND_LABELS.checkedResults,
						slots: [markedIncorrectSlot(resultsMarkedIncorrect, scope)],
					}
				: undefined,
	},
	{
		key: "feedback",
		title: "Feedback",
		icon: MessageSquareTextIcon,
		noun: (count) => (count === 1 ? "piece of feedback" : "pieces of feedback"),
		perBucket: (bucket) => bucket.feedback,
		total: ({ feedback }) => feedback && slotsTotal(overviewFeedbackSlots(feedback)),
		slots: ({ feedback }, scope) => (feedback ? overviewFeedbackSlots(feedback, scope) : []),
	},
];

/** The row's columns by how many tiles it holds, so no tile stands alone on a wide screen. */
const GRID_COLUMNS: Partial<Record<number, string>> = {
	1: "",
	2: "@xl:grid-cols-2",
	3: "@3xl:grid-cols-3",
};

export function ReviewPipeline({
	state,
	previous,
	previousName,
	scope,
	stages,
	"aria-label": label = "Stages",
	lastTile,
	workspaceSlug,
}: ReviewPipelineProps) {
	const busy = state.status === "loading" || state.stale;
	const shown =
		stages === undefined ? REVIEW_STAGES : REVIEW_STAGES.filter(({ key }) => stages.includes(key));
	const tiles = shown.length + (lastTile === undefined ? 0 : 1);
	return (
		<div className="@container">
			<ul
				aria-busy={busy || undefined}
				data-stale={state.status === "ready" && state.stale}
				aria-label={label}
				className={cn(
					"grid grid-cols-1 gap-3",
					GRID_COLUMNS[tiles] ?? "@xl:grid-cols-2 @5xl:grid-cols-4",
				)}
			>
				{shown.map((stage) => (
					<li key={stage.key} className="flex">
						{state.status === "ready" ? (
							<ReviewStageTile
								stage={stage}
								overview={state.overview}
								previous={previous}
								previousName={previousName}
								stale={state.stale}
								scope={scope}
								workspaceSlug={workspaceSlug}
							/>
						) : (
							<StageSkeleton />
						)}
					</li>
				))}
				{lastTile !== undefined && <li className="flex">{lastTile}</li>}
			</ul>
			{busy && <span className="sr-only">Loading what the reviews did</span>}
		</div>
	);
}

export function ReviewStageTile({
	stage,
	overview,
	previous,
	previousName,
	stale,
	scope,
	workspaceSlug,
	calendar = false,
	showAxis = true,
	comparison,
	selected,
	onSelect,
}: {
	stage: StageDef;
	overview: ReviewOverview;
	previous: PreviousReviewPeriodState;
	previousName: string;
	/** The overview is the previous range's, which nothing may be set against. */
	stale: boolean;
	scope: OutcomeScope;
	workspaceSlug?: string;
	calendar?: boolean;
	showAxis?: boolean;
	comparison?: readonly (number | null)[];
	selected?: number;
	onSelect?: (date: number) => void;
}) {
	const Icon = stage.icon;
	const total = stage.total(overview);
	// Set against the period before once both are in; until then its line is held, so the tile does
	// not move when the comparison lands.
	let delta: string | null | undefined = null;
	if (previous.status === "error" || previous.status === "none") {
		delta = undefined;
	} else if (previous.status === "ready" && !stale) {
		// A change is only said between two whole totals.
		const now = exactCount(total);
		const before = exactCount(stage.total(previous.period.overview));
		delta =
			now === undefined || before === undefined
				? undefined
				: deltaPhrase(now, before, previousName);
	}
	const slots = stage.slots(overview, scope);
	if (calendar && stage.key === "reviews") {
		const failed = slots.find((slot) => slot.key === "FAILED");
		const finished = exactCount(finishedCount(overview.reviews));
		if (failed && failed.count > 0 && finished !== undefined) {
			failed.label = `failed (${percentText(shareOf(failed.count, finished))} of finished reviews)`;
		}
	}
	const body = (
		<>
			{!calendar && (
				<CardHeader>
					<CardTitle className="flex items-center gap-2 text-sm font-medium">
						<Icon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
						<CardTitleLink
							workspaceSlug={workspaceSlug}
							destination={{ list: stage.key, search: scopeSearch(scope) }}
						>
							{stage.title}
						</CardTitleLink>
					</CardTitle>
				</CardHeader>
			)}
			<CardContent>
				<OutcomeMix
					total={total}
					sideBySide={calendar}
					heading={
						calendar && exactCount(total) === undefined ? (
							<CardTitleLink
								workspaceSlug={workspaceSlug}
								destination={{ list: stage.key, search: scopeSearch(scope) }}
							>
								{stage.title}
							</CardTitleLink>
						) : undefined
					}
					info={
						calendar && stage.note !== undefined ? (
							<InfoTip label="About results" lead={stage.note} />
						) : undefined
					}
					slots={slots}
					flags={stage.flags?.(overview, scope)}
					noun={stage.noun}
					totalLink={
						workspaceSlug === undefined ? undefined : (
							<ReviewListLink
								workspaceSlug={workspaceSlug}
								destination={{ list: stage.key, search: scopeSearch(scope) }}
							/>
						)
					}
					label={OUTCOME_LEGEND_LABELS[stage.key]}
					delta={delta}
					workspaceSlug={workspaceSlug}
					trailing={
						stage.key === "reviews" && !calendar ? (
							<FailedShare overview={overview} scope={scope} workspaceSlug={workspaceSlug} />
						) : undefined
					}
				>
					{/* Drawn at zero too, so the tiles beside each other keep their rows in line. */}
					<BucketBars
						rows={overview.buckets.map((bucket) => ({
							start: bucket.start.getTime(),
							count: stage.perBucket(bucket),
						}))}
						bucket={overview.bucket}
						withheldLabel={REVIEW_FIGURE_WITHHELD}
						span={{ from: overview.from, to: overview.to }}
						name={stage.title}
						showAxis={showAxis}
						fill={VOLUME_FILL}
						previous={comparison}
						selected={selected}
						onSelect={onSelect}
					/>
				</OutcomeMix>
				{!calendar && stage.note !== undefined && (
					<p className={cn("mt-2", OVERVIEW_TYPE.note)}>{stage.note}</p>
				)}
			</CardContent>
		</>
	);
	return calendar ? (
		body
	) : (
		<Card size="sm" className="w-full">
			{body}
		</Card>
	);
}

/** Reviews of the range not finished yet, queued or running, opening the Reviews table at them. */
function openReviewsSlot(reviews: ReviewStatusCounts, scope: OutcomeScope): OutcomeSlot {
	return {
		key: "open",
		def: REVIEW_STATUS_DEFS.RUNNING,
		label: "not finished yet",
		...shownSum([reviews.queued, reviews.running].map(shownFigure)),
		target: {
			list: "reviews",
			search: { ...scopeSearch(scope), status: ["QUEUED", "RUNNING"] },
		},
	};
}

function FailedShare({
	overview: { reviews },
	scope,
	workspaceSlug,
}: {
	overview: ReviewOverview;
	scope: OutcomeScope;
	workspaceSlug?: string;
}) {
	const failed = reviews.failed ?? undefined;
	const finished = exactCount(finishedCount(reviews));
	// A share needs both whole; a withheld count is already named in the legend.
	if (failed === undefined || failed === 0 || finished === undefined) {
		return null;
	}
	const share = shareOf(failed, finished);
	const text = (
		<>
			<span className={OVERVIEW_TYPE.value}>{percentText(share)}</span> failed
		</>
	);
	return (
		<span
			data-tone="secondary"
			title={`${failed} of ${finished} finished reviews`}
			className={cn("inline-flex items-center gap-1.5", OVERVIEW_TYPE.label)}
		>
			<FailedIcon aria-hidden className="size-3.5 shrink-0 text-muted-foreground" />
			{workspaceSlug === undefined ? (
				<span>{text}</span>
			) : (
				<InlineLink
					tone="count"
					aria-label={`${percentText(share)} failed, ${failed} of ${finished} finished reviews`}
					render={
						<ReviewListLink
							workspaceSlug={workspaceSlug}
							destination={{
								list: "reviews",
								search: { ...scopeSearch(scope), status: ["FAILED"] },
							}}
						/>
					}
				>
					{text}
				</InlineLink>
			)}
		</span>
	);
}

const FailedIcon = REVIEW_STATUS_DEFS.FAILED.icon;

/** A tile's shape while the overview loads: the title, the number, the bars, the legend. */
export function StageSkeleton() {
	return (
		<Card size="sm" className="w-full" aria-hidden>
			<CardHeader>
				<Skeleton className="h-4 w-24" />
			</CardHeader>
			<CardContent className="flex flex-col gap-3">
				<Skeleton className="h-6 w-16" />
				<Skeleton className="h-16 w-full" />
				<Skeleton className="h-4 w-40" />
			</CardContent>
		</Card>
	);
}
