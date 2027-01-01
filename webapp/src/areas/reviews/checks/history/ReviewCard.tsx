import { ChevronDownIcon, ChevronUpIcon } from "lucide-react";
import { type ReactNode, useState } from "react";

import { cn } from "cn";
import type { ItemRef, OwnFeedbackRef, CheckList } from "@/api/types.gen";
import { exposedFeedback } from "@/components/practice-vocabulary/own-delivery-state-defs";
import { Button } from "@/components/ui/button";
import { CurrentList, CurrentListItem } from "@/components/ui/current-list";
import { TimelineTitle } from "@/components/ui/timeline";
import { ItemReference } from "@/integrations/items/ItemReference";
import { refText } from "@/integrations/items/ladder";
import { formatShortDay, formatTime } from "@/lib/dates";

import { ReviewCheckRow } from "./ReviewCheckRow";
import type { ReviewEntry } from "./reviews";
import { TimelineItem } from "./TimelineItem";

export interface ReviewCardProps {
	/** Only the signed-in reader's own checks may offer native context. */
	ownEvidence?: boolean;
	review: ReviewEntry;
	/**
	 * The reader's feedback from the review, under its checks, as the caller draws it with any
	 * response controls. It gets only the feedback that reached the reader. Without it, or where an
	 * check's own detail shows, the card lists no feedback.
	 */
	renderFeedback?: (feedback: OwnFeedbackRef[]) => ReactNode;
	/** Route-owned, lazy detail for one check. */
	renderCheck?: (result: CheckList) => ReactNode;
	/** Off on a practice's own level, where every row is that practice and no row repeats it. */
	showPracticeName?: boolean;
	/**
	 * Whether a result arrives open; without it every one does. Whoever places the card decides: a
	 * practice's own level opens one row by its rule (`practice-profile/check-filter.ts`).
	 */
	openOnArrival?: (result: CheckList) => boolean;
	/** The check a link asked for, which its row marks as selected. */
	selectedCheckId?: string;
	/** Every row is a match of the search, and wears the accent's bar. */
	marksSearchMatches?: boolean;
	/** Set on the last card while earlier reviews exist below the fold. */
	tailContinues?: boolean;
}

const COLLAPSED_RESULT_COUNT = 3;

function resultPriority({ outcome }: CheckList): number {
	return outcome === "NOT_MET" ? 0 : 1;
}

export function ReviewCard({
	review,
	ownEvidence,
	renderFeedback,
	renderCheck,
	showPracticeName = true,
	openOnArrival,
	selectedCheckId,
	marksSearchMatches = false,
	tailContinues = false,
}: ReviewCardProps) {
	const [showAllResults, setShowAllResults] = useState(false);
	const { checks, feedback } = review;
	// Only feedback that reached the reader is listed; the band goes when none did.
	const delivered = exposedFeedback(feedback);
	const at = review.review.createdAt;
	const merged = checks.length === 1;
	const hiddenCount = Math.max(0, checks.length - COLLAPSED_RESULT_COUNT);
	const orderedResults = [...checks].sort((a, b) => resultPriority(a) - resultPriority(b));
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
				<CurrentList currentId={selectedCheckId} render={<ul className="divide-y" />}>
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
							<ReviewCheckRow
								check={result}
								ownEvidence={ownEvidence}
								details={renderCheck?.(result)}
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
								: `Show ${hiddenCount} more ${hiddenCount === 1 ? "check" : "checks"}`}
							{showAllResults ? (
								<ChevronUpIcon data-icon="inline-end" />
							) : (
								<ChevronDownIcon data-icon="inline-end" />
							)}
						</Button>
					</div>
				)}
				{renderCheck === undefined && renderFeedback !== undefined && delivered.length > 0 && (
					<div className="border-t bg-sidebar px-4 py-3">{renderFeedback(delivered)}</div>
				)}
			</div>
		</TimelineItem>
	);
}

function ReviewedItem({ item, tone }: { item: ItemRef; tone: "head" | "line" }) {
	return (
		<div
			className={
				tone === "head"
					? "min-w-0 border-b px-4 py-3 text-sm"
					: "min-w-0 text-xs text-muted-foreground"
			}
		>
			<TimelineTitle render={<span className="sr-only" />}>
				{refText(item.reference, "placed")}
			</TimelineTitle>
			<ItemReference to={item.reference} level="placed" />
		</div>
	);
}
