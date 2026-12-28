import { ChevronDownIcon, ChevronUpIcon } from "lucide-react";
import { type ReactNode, useState } from "react";

import { cn } from "cn";
import type { ItemRef, OwnFeedbackRef, ResultList } from "@/api/types.gen";
import { reviewedWorkIcon } from "@/components/icons/reviewed-work-icon";
import { exposedFeedback } from "@/components/practice-vocabulary/own-delivery-state-defs";
import { Button } from "@/components/ui/button";
import { CurrentList, CurrentListItem } from "@/components/ui/current-list";
import { InlineLink } from "@/components/ui/inline-link";
import { DotSeparator } from "@/components/ui/separator";
import { TimelineTitle } from "@/components/ui/timeline";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { formatShortDay, formatTime } from "@/lib/dates";
import { hasText } from "@/lib/text";

import { ReviewResultRow } from "./ReviewResultRow";
import type { ReviewEntry } from "./reviews";
import { TimelineItem } from "./TimelineItem";

export interface ReviewCardProps {
	review: ReviewEntry;
	/**
	 * The reader's feedback from the review, under its observations, as the caller draws it with any
	 * response controls. It gets only the feedback that reached the reader. Without it, or where an
	 * observation's own detail shows, the card lists no feedback.
	 */
	renderFeedback?: (feedback: OwnFeedbackRef[]) => ReactNode;
	/** Route-owned, lazy detail for one observation. */
	renderObservation?: (result: ResultList) => ReactNode;
	/** Off on a practice's own level, where every row is that practice and no row repeats it. */
	showPracticeName?: boolean;
	/**
	 * Whether a result arrives open; without it every one does. Whoever places the card decides: a
	 * practice's own level opens one row by its rule (`practice-profile/observation-filter.ts`).
	 */
	openOnArrival?: (result: ResultList) => boolean;
	/** The observation a link asked for, which its row marks as selected. */
	selectedResultId?: string;
	/** Every row is a match of the search, and wears the accent's bar. */
	marksSearchMatches?: boolean;
	/** Set on the last card while earlier reviews exist below the fold. */
	tailContinues?: boolean;
}

const COLLAPSED_RESULT_COUNT = 3;

function resultPriority({ outcome }: ResultList): number {
	return outcome === "NOT_MET" ? 0 : 1;
}

export function ReviewCard({
	review,
	renderFeedback,
	renderObservation,
	showPracticeName = true,
	openOnArrival,
	selectedResultId,
	marksSearchMatches = false,
	tailContinues = false,
}: ReviewCardProps) {
	const [showAllResults, setShowAllResults] = useState(false);
	const { results, feedback } = review;
	// Only feedback that reached the reader is listed; the band goes when none did.
	const delivered = exposedFeedback(feedback);
	const at = review.review.createdAt;
	const merged = results.length === 1;
	const hiddenCount = Math.max(0, results.length - COLLAPSED_RESULT_COUNT);
	const orderedResults = [...results].sort((a, b) => resultPriority(a) - resultPriority(b));
	const visibleResults = showAllResults
		? orderedResults
		: orderedResults.slice(0, COLLAPSED_RESULT_COUNT);

	return (
		<TimelineItem
			at={at}
			label={
				<>
					<span className="text-sm font-semibold text-foreground">{formatShortDay(at)}</span>
					{formatTime(at)}
				</>
			}
			tailContinues={tailContinues}
		>
			<div className="min-w-0 overflow-hidden rounded-xl border bg-background">
				{!merged && <ReviewedItem item={review.review.item} tone="head" />}
				<CurrentList currentId={selectedResultId} render={<ul className="divide-y" />}>
					{visibleResults.map((result) => (
						<CurrentListItem
							itemId={result.id}
							className={cn(marksSearchMatches && "relative")}
							// A row whose arrival state changes starts again from it: the open state is the
							// row's own, so a filter that moves the target must remount the row to move it.
							key={`${result.id}:${String(openOnArrival?.(result) ?? true)}`}
						>
							{marksSearchMatches && (
								<span
									aria-hidden
									data-selected-rail
									className="absolute inset-y-0 start-0 z-10 w-0.5 bg-brand"
								/>
							)}
							<ReviewResultRow
								result={result}

								details={renderObservation?.(result)}
								defaultOpen={openOnArrival?.(result) ?? true}
								showPracticeName={showPracticeName}
								work={merged ? <ReviewedItem item={review.review.item} tone="line" /> : undefined}
							/>
						</CurrentListItem>
					))}
				</CurrentList>
				{hiddenCount > 0 && (
					<div className="border-t px-4 py-2">
						<Button
							type="button"
							variant="quiet"
							size="sm"
							className="h-8"
							onClick={() => setShowAllResults((current) => !current)}
						>
							{showAllResults
								? "Show less"
								: `Show ${hiddenCount} more ${hiddenCount === 1 ? "observation" : "observations"}`}
							{showAllResults ? (
								<ChevronUpIcon data-icon="inline-end" />
							) : (
								<ChevronDownIcon data-icon="inline-end" />
							)}
						</Button>
					</div>
				)}
				{renderObservation === undefined &&
					renderFeedback !== undefined &&
					delivered.length > 0 && (
						<div className="border-t bg-sidebar px-4 py-3">{renderFeedback(delivered)}</div>
					)}
			</div>
		</TimelineItem>
	);
}

function ReviewedItem({ item, tone }: { item: ItemRef; tone: "head" | "line" }) {
	const Icon = reviewedWorkIcon(item.kind, item.provider ?? undefined);
	const identity = item.label;
	const isHead = tone === "head";
	const typography = isHead ? "text-sm font-medium" : "text-xs";
	// The review's event takes its name from the work it reviewed, so a screen reader moving by event
	// hears the item, then the day. The title is the text inside the link: the link's own "(opens in a
	// new tab)" is not part of the event's name.
	const name = hasText(item.url) ? (
		<Tooltip>
			<TooltipTrigger
				render={
					<InlineLink href={item.url} external size={isHead ? "sm" : "xs"} className="flex min-w-0">
						<TimelineTitle render={<span className="truncate" />}>{identity}</TimelineTitle>
					</InlineLink>
				}
			/>
			<TooltipContent className="max-w-80 text-pretty">{identity}</TooltipContent>
		</Tooltip>
	) : (
		<TimelineTitle render={<span className={cn("truncate", typography)} />}>
			{identity}
		</TimelineTitle>
	);

	if (isHead) {
		return (
			<div className="flex min-w-0 items-start gap-2.5 border-b px-4 py-3">
				<Icon className="mt-0.5 size-3.5 shrink-0 text-muted-foreground" />
				<div className="flex min-w-0 flex-col gap-0.5">
					{name}
					{hasText(item.container) && (
						<span className="truncate text-xs text-muted-foreground">{item.container}</span>
					)}
				</div>
			</div>
		);
	}

	return (
		<span className="flex min-w-0 items-center gap-1.5 text-xs text-muted-foreground">
			<Icon className="size-3.5 shrink-0" />
			{name}
			{hasText(item.container) && (
				<>
					<DotSeparator />
					<span className="min-w-0 flex-1 truncate">{item.container}</span>
				</>
			)}
		</span>
	);
}
