import { SplitIcon } from "lucide-react";

import { cn } from "cn";
import type { FeedbackDestinationCount } from "@/api/types.gen";
import { InfoTip } from "@/components/patterns/content/InfoTip";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { InlineLink } from "@/components/ui/inline-link";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { Table, TableBody, TableCell, TableHead, TableRow } from "@/components/ui/table";
import { toolByProvider } from "@/domain/integrations/tools";
import type { PanelState } from "@/lib/panel-state";
import { REVIEW_FIGURE_WITHHELD } from "@/lib/small-counts";
import { CardTitleLink } from "@/modules/reviews/history/shared/CardTitleLink";
import { OVERVIEW_TYPE } from "@/modules/reviews/history/shared/overview-type-scale";
import {
	type AttentionRange,
	type OutcomeScope,
	scopeSearch,
} from "@/modules/reviews/history/shared/review-list-target";
import type { OverviewRegionState } from "@/modules/reviews/history/shared/review-states";
import { ReviewListLink } from "@/modules/reviews/history/shared/ReviewListLink";

import { FEEDBACK_DELIVERY_DEFS } from "./feedback-delivery-defs";

export type DeliveredByToolState = PanelState<{
	counts: FeedbackDestinationCount[];
	stale: boolean;
}>;

export interface DeliveredFeedbackCardProps {
	workspaceSlug: string;
	/** The range as the lists' day filters, so every row opens the rows it counts. */
	scope: OutcomeScope;
	/** The range on screen by name: "in the last 30 days". */
	range: AttentionRange;
	/** The overview of the range, which says whether its feedback counts can be shown. */
	overview: OverviewRegionState;
	delivered: DeliveredByToolState;
}

export function DeliveredFeedbackCard({
	workspaceSlug,
	scope,
	range,
	overview,
	delivered,
}: DeliveredFeedbackCardProps) {
	return (
		<Card size="sm" className="w-full" role="region" aria-label="Delivered by tool">
			<CardHeader>
				<CardTitle className="flex items-center gap-2 text-sm font-medium">
					<SplitIcon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
					<CardTitleLink
						workspaceSlug={workspaceSlug}
						destination={{ list: "feedback", search: scopeSearch(scope) }}
					>
						Delivered by tool
					</CardTitleLink>
					<InfoTip label="About delivered feedback">
						<p>
							The feedback that reached the work, by the tool that holds the work. Each count opens
							what it counts.
						</p>
					</InfoTip>
				</CardTitle>
			</CardHeader>
			<CardContent>
				<DeliveredRows
					state={shownState(delivered, overview)}
					empty={`Nothing delivered ${range.during}`}
					workspaceSlug={workspaceSlug}
					scope={scope}
				/>
			</CardContent>
		</Card>
	);
}

type ShownState = PanelState<{ counts: FeedbackDestinationCount[] }> | { status: "withheld" };

/** The queries are keyed by range. A placeholder belongs to the previous range. */
function shownState(delivered: DeliveredByToolState, overview: OverviewRegionState): ShownState {
	const counted = overview.status === "ready" && !overview.stale ? overview.overview : undefined;
	if (counted !== undefined && (counted.feedback === null || counted.feedback.delivered === null)) {
		return { status: "withheld" };
	}
	if (counted === undefined || (delivered.status === "ready" && delivered.stale)) {
		return { status: "loading" };
	}
	return delivered;
}

function DeliveredRows({
	state,
	empty,
	workspaceSlug,
	scope,
}: {
	state: ShownState;
	empty: string;
	workspaceSlug: string;
	scope: OutcomeScope;
}) {
	if (state.status === "withheld") {
		return <p className={OVERVIEW_TYPE.empty}>{REVIEW_FIGURE_WITHHELD}</p>;
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not load delivered feedback by tool"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading delivered feedback by tool…">
				<div className="flex flex-col gap-1">
					<Skeleton className="h-4 w-full" />
					<Skeleton className="h-4 w-40" />
				</div>
			</LoadingRegion>
		);
	}
	if (state.counts.length === 0) {
		return <p className={OVERVIEW_TYPE.empty}>{empty}</p>;
	}
	return (
		<Table aria-label="Delivered by tool" className="table-fixed">
			<TableBody>
				{state.counts.map((row) => (
					<ToolRow key={row.tool} row={row} workspaceSlug={workspaceSlug} scope={scope} />
				))}
			</TableBody>
		</Table>
	);
}

function ToolRow({
	row: { tool: provider, count },
	workspaceSlug,
	scope,
}: {
	row: FeedbackDestinationCount;
	workspaceSlug: string;
	scope: OutcomeScope;
}) {
	// The list can filter only by a tool that this build knows.
	const tool = provider === null ? undefined : toolByProvider.get(provider);
	const Icon = tool?.mark ?? FEEDBACK_DELIVERY_DEFS.DELIVERED.icon;
	return (
		<TableRow divider="none" className="relative">
			<TableHead scope="row" className={cn("h-auto py-0.5 pl-0 font-normal", OVERVIEW_TYPE.label)}>
				<span className="flex min-w-0 items-center gap-1.5">
					<Icon aria-hidden className="size-3.5 shrink-0" />
					{tool === undefined ? (
						<span className="truncate">Another tool</span>
					) : (
						<InlineLink
							tone="inherit"
							lines={1}
							className="after:absolute after:inset-0"
							aria-label={`${count}, ${tool.name}`}
							render={
								<ReviewListLink
									workspaceSlug={workspaceSlug}
									destination={{
										list: "feedback",
										search: { ...scopeSearch(scope), tool: tool.provider },
									}}
								/>
							}
						>
							{tool.name}
						</InlineLink>
					)}
				</span>
			</TableHead>
			<TableCell className={cn("w-16 px-0 py-0.5 text-right", OVERVIEW_TYPE.value)}>
				{count}
			</TableCell>
		</TableRow>
	);
}
