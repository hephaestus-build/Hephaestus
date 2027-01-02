import { SplitIcon } from "lucide-react";
import type { ReactNode } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";

import { cn } from "cn";
import type { ReasonCount, ReviewOverviewFeedbackCounts } from "@/api/types.gen";
import { InfoLines, InfoTip } from "@/components/patterns/content/InfoTip";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { type BadgeVariant, statusToneClass } from "@/components/patterns/status/status-def";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { InlineLink } from "@/components/ui/inline-link";
import { DotSeparator } from "@/components/ui/separator";
import { Skeleton } from "@/components/ui/skeleton";
import { Table, TableBody, TableCell, TableHead, TableRow } from "@/components/ui/table";
import type { PanelState } from "@/lib/panel-state";
import {
	exactCount,
	REVIEW_FIGURE_WITHHELD,
	shownFigure,
	shownSum,
	sumText,
} from "@/lib/small-counts";

import { PROBLEM_THRESHOLDS } from "@/domain/reviews/review-attention-thresholds";
import { percentText, shareOf } from "@/lib/numbers";
import { CardTitleLink } from "@/modules/reviews/history/shared/CardTitleLink";
import { OVERVIEW_TYPE } from "@/modules/reviews/history/shared/overview-type-scale";
import {
	type AttentionGroup,
	type AttentionRange,
	type OutcomeScope,
	scopeSearch,
} from "@/modules/reviews/history/shared/review-list-target";
import type {
	OverviewRegionState,
	ReviewCountState,
} from "@/modules/reviews/history/shared/review-states";
import { ReviewListLink } from "@/modules/reviews/history/shared/ReviewListLink";
import {
	type BreakdownRow,
	type DeliveredCounts,
	deliveredByDestination,
	withheldByReason,
} from "./delivery-breakdown";

export type DeliveredByDestinationState = PanelState<{
	counts: DeliveredCounts;
	stale: boolean;
}>;

/** Withheld feedback of the range by reason, as the table's "Why withheld" filter counts it. */
export type WithheldByReasonState = PanelState<{
	counts: ReasonCount[];
	stale: boolean;
}>;

export interface DeliveryBreakdownCardProps {
	workspaceSlug: string;
	/** The range as the lists' day filters, so every row opens the rows it counts. */
	scope: OutcomeScope;
	/** The range on screen by name: "in the last 30 days". */
	range: AttentionRange;
	/** The overview of the range, which controls which feedback counts can be shown. */
	overview: OverviewRegionState;
	delivered: DeliveredByDestinationState;
	withheld: WithheldByReasonState;
	/** Feedback of the range that failed to deliver, out of the feedback sent in it. */
	failedDeliveries: AttentionGroup<ReviewCountState>;
}

export function DeliveryBreakdownCard({
	workspaceSlug,
	scope,
	range,
	overview,
	delivered,
	withheld,
	failedDeliveries,
}: DeliveryBreakdownCardProps) {
	const feedback =
		overview.status === "ready" && !overview.stale ? overview.overview.feedback : undefined;
	return (
		<Card size="sm" className="w-full" role="region" aria-label="Delivered and withheld">
			<CardHeader>
				<CardTitle className="flex items-center gap-2 text-sm font-medium">
					<SplitIcon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
					<CardTitleLink
						workspaceSlug={workspaceSlug}
						destination={{ list: "feedback", search: scopeSearch(scope) }}
					>
						Delivered and withheld
					</CardTitleLink>
					<InfoTip label="About delivered and withheld feedback">
						<InfoLines lines={BREAKDOWN_INFO} />
					</InfoTip>
				</CardTitle>
			</CardHeader>
			{/* Two short tables side by side from a medium width, then the failure figure as the
			    card's foot, at the bottom of the card whatever the tile beside it holds. */}
			<CardContent className="@container flex flex-1 flex-col gap-4">
				{feedback === null ? (
					<p className={OVERVIEW_TYPE.empty}>The feedback breakdown is not shown for this range.</p>
				) : (
					<div className="grid grid-cols-1 gap-x-6 gap-y-4 @md:grid-cols-2">
						<BreakdownTable
							caption="Delivered"
							countTotal={({ byDestination }) =>
								byDestination.reduce((sum, row) => sum + row.count, 0)
							}
							what="delivered feedback by where it appeared"
							state={breakdownState(delivered, feedback?.delivered)}
							empty={`Nothing delivered ${range.during}`}
							rows={(counts) =>
								deliveredByDestination(
									{
										...counts,
										partlyDelivered:
											feedback?.failed === null || feedback?.unconfirmed === null
												? null
												: counts.partlyDelivered,
									},
									scope,
								)
							}
							workspaceSlug={workspaceSlug}
						/>
						<BreakdownTable
							caption="Withheld by reason"
							what="withheld feedback by reason"
							state={withheldState(withheld, feedback)}
							empty={`Nothing withheld ${range.during}`}
							rows={({ reasons, rejected }) => withheldByReason(reasons, { rejected }, scope)}
							workspaceSlug={workspaceSlug}
						/>
					</div>
				)}
				<div
					role="group"
					aria-label="Failures"
					className="mt-auto grid grid-cols-[1fr_auto] items-baseline gap-x-4 gap-y-1 border-t pt-3"
				>
					<RateLine
						workspaceSlug={workspaceSlug}
						rate={DELIVERY_FAILURE_RATE}
						group={failedDeliveries}
					/>
				</div>
			</CardContent>
		</Card>
	);
}

/** The card's (i), one short line a term, in the style of the review time's. */
const BREAKDOWN_INFO = [
	{
		term: "Delivered",
		text: "counts feedback whose delivery is complete, by where it appeared.",
	},
	{
		term: "Partly delivered",
		text: "counts feedback that appeared on the work while another part failed or is not confirmed. Its count is separate from Delivered.",
	},
	{
		term: "Withheld",
		text: "counts the feedback that was not sent, by reason. Rejected feedback is here too.",
	},
	{
		term: "Feedback failed to deliver",
		text: "is the share of the feedback sent that failed. It includes partly delivered feedback when another part failed. Above 5% it is red.",
	},
	{
		term: "Each count",
		text: "opens the table of what it counts.",
	},
];

interface WithheldCounts {
	reasons: ReasonCount[];
	rejected: ReviewOverviewFeedbackCounts["rejected"];
}

/** The queries are keyed by range. A placeholder belongs to the previous range. */
function breakdownState<T>(
	breakdown: PanelState<{ counts: T; stale: boolean }>,
	count: number | null | undefined,
): BreakdownState<T> {
	if (count === null) {
		return { status: "withheld" };
	}
	if (count === undefined || (breakdown.status === "ready" && breakdown.stale)) {
		return { status: "loading" };
	}
	return breakdown;
}

function withheldState(
	withheld: WithheldByReasonState,
	feedback: ReviewOverviewFeedbackCounts | undefined,
): BreakdownState<WithheldCounts> {
	const state = breakdownState(withheld, feedback?.withheld);
	return state.status === "ready"
		? { status: "ready", counts: { reasons: state.counts, rejected: feedback?.rejected ?? null } }
		: state;
}

type BreakdownState<T> = PanelState<{ counts: T }> | { status: "withheld" };

function BreakdownTable<T>({
	caption,
	what,
	state,
	empty,
	rows,
	countTotal,
	workspaceSlug,
}: {
	caption: string;
	what: string;
	state: BreakdownState<T>;
	empty: string;
	rows: (counts: T) => BreakdownRow[];
	countTotal?: (counts: T) => number;
	workspaceSlug: string;
}) {
	let body: ReactNode = null;
	let total: ReactNode = null;
	if (state.status === "withheld") {
		total = REVIEW_FIGURE_WITHHELD;
	} else if (state.status === "error") {
		body = (
			<QueryErrorAlert
				error={state.error}
				title={`We could not load ${what}`}
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	} else if (state.status === "loading") {
		body = (
			<LoadingRegion label={`Loading ${what}…`}>
				<div className="flex flex-col gap-1">
					<Skeleton className="h-4 w-full" />
					<Skeleton className="h-4 w-40" />
				</div>
			</LoadingRegion>
		);
	} else {
		const shown = rows(state.counts);
		total =
			countTotal?.(state.counts) ?? sumText(shownSum(shown.map((row) => shownFigure(row.count))));
		body =
			shown.length === 0 ? (
				<p className={OVERVIEW_TYPE.empty}>{empty}</p>
			) : (
				<Table aria-label={caption} className="table-fixed">
					<TableBody>
						{shown.map((row) => (
							<BreakdownTableRow key={row.key} row={row} workspaceSlug={workspaceSlug} />
						))}
					</TableBody>
				</Table>
			);
	}
	return (
		<div className="flex min-w-0 flex-col gap-1">
			<div className="flex items-baseline justify-between gap-4 border-b pb-1">
				<p className={OVERVIEW_TYPE.caption}>{caption}</p>
				{total !== null && <p className={OVERVIEW_TYPE.caption}>{total}</p>}
			</div>
			{body}
		</div>
	);
}

function BreakdownTableRow({ row, workspaceSlug }: { row: BreakdownRow; workspaceSlug: string }) {
	const Icon = row.def.icon;
	return (
		<TableRow divider="none" className="relative">
			<TableHead scope="row" className={cn("h-auto py-0.5 pl-0 font-normal", OVERVIEW_TYPE.label)}>
				<span className="flex min-w-0 items-center gap-1.5">
					<Icon aria-hidden className="size-3.5 shrink-0" />
					{row.target === undefined ? (
						<span className="truncate">{row.def.label}</span>
					) : (
						<InlineLink
							tone="inherit"
							lines={1}
							className="after:absolute after:inset-0"
							aria-label={`${sumText(row.count === null ? null : shownFigure(row.count))}, ${row.def.label}`}
							render={<ReviewListLink workspaceSlug={workspaceSlug} destination={row.target} />}
						>
							{row.def.label}
						</InlineLink>
					)}
				</span>
			</TableHead>
			<TableCell
				className={cn(
					"px-0 py-0.5 text-right",
					row.count === null ? OVERVIEW_TYPE.meta : cn("w-16", OVERVIEW_TYPE.value),
				)}
			>
				{row.count ?? REVIEW_FIGURE_WITHHELD}
			</TableCell>
		</TableRow>
	);
}

type RateTone = Extract<BadgeVariant, "secondary" | "destructive">;

interface RateDef {
	term: string;
	/** For the loading and error states: "feedback that failed to deliver". */
	what: string;
	link: (count: number, of: number | undefined) => string;
	tone: (share: number) => RateTone;
}

const DELIVERY_FAILURE_RATE: RateDef = {
	term: "Feedback failed to deliver",
	what: "feedback that failed to deliver",
	link: (count, of) => (of === undefined ? `${count} failed` : `${count} of ${of} sent`),
	tone: (share) =>
		share > PROBLEM_THRESHOLDS.deliveriesDestructiveAbove ? "destructive" : "secondary",
};

function RateLine({
	workspaceSlug,
	rate,
	group: { state, list, of },
}: {
	workspaceSlug: string;
	rate: RateDef;
	group: AttentionGroup<ReviewCountState>;
}) {
	if (state.status === "error") {
		return (
			<div className="col-span-2">
				<QueryErrorAlert
					error={state.error}
					title={`We could not load ${rate.what}`}
					onRetry={state.onRetry}
					pending={state.pending}
				/>
			</div>
		);
	}
	if (state.status === "loading") {
		return (
			<LoadingRegion label={`Loading ${rate.what}…`}>
				<div className="col-span-2">
					<Skeleton className="h-4 w-48" />
				</div>
			</LoadingRegion>
		);
	}
	const failed = exactCount(state.total);
	const share = of === undefined || failed === undefined ? undefined : shareOf(failed, of);
	const tone: RateTone = share === undefined ? "secondary" : rate.tone(share);
	return (
		<div
			data-tone={tone}
			aria-busy={state.stale || undefined}
			className="contents"
			data-stale={state.stale}
		>
			<p data-rate className={cn("min-w-0", OVERVIEW_TYPE.label)}>
				{rate.term}
				{failed === undefined && (
					<>
						<DotSeparator inline />
						{REVIEW_FIGURE_WITHHELD}
					</>
				)}
				{failed !== undefined && failed > 0 && (
					<>
						<DotSeparator inline />
						<InlineLink
							tone="count"
							render={<ReviewListLink workspaceSlug={workspaceSlug} destination={list} />}
						>
							{rate.link(failed, of)}
						</InlineLink>
					</>
				)}
			</p>
			<p
				className={cn(
					"w-16 text-right",
					OVERVIEW_TYPE.value,
					tone !== "secondary" && statusToneClass(tone),
				)}
			>
				{share === undefined ? failed : percentText(share)}
			</p>
		</div>
	);
}
