import type { ReactNode } from "react";

import { cn } from "cn";
import type { ItemRef } from "@/api/types.gen";
import {
	RecordDayTable,
	type RecordTableColumn,
	RecordTableSkeleton,
} from "@/areas/reviews/practice-trace/RecordTable";
import { definitionFor, statusToneClass } from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { ItemReference } from "@/integrations/items/ItemReference";

import { TableCell } from "@/components/ui/table";

import { rendersContent } from "@/lib/react-node";

import { outcomeCounts, practicesLabel, type ReviewSaw } from "./review-saw";
import { ReviewOrdinalTag } from "./review-tags";

function leadColumns(timeLabel: string): RecordTableColumn[] {
	return [{ label: timeLabel, className: "w-24 whitespace-nowrap" }, { label: "Work" }];
}

export interface ReviewDayTableProps<TReview> {
	"aria-label": string;
	/**
	 * The head over the review's time, in the word its date filter uses: "Requested" where the time
	 * is when the review was asked for, "Reviewed" where it is when it finished.
	 */
	timeLabel?: string;
	columns: readonly RecordTableColumn[];
	reviews: readonly TReview[];
	dateOf: (review: TReview) => Date;
	reviewKey: (review: TReview) => string;
	renderRow: (review: TReview) => ReactNode;
	empty: ReactNode;
	/** Placeholder rows after the reviews while the next page loads. */
	loadingMore?: number;
}

export function ReviewDayTable<TReview>({
	timeLabel = "Reviewed",
	columns,
	reviews,
	reviewKey,
	...table
}: ReviewDayTableProps<TReview>) {
	return (
		<RecordDayTable
			{...table}
			columns={[...leadColumns(timeLabel), ...columns]}
			rows={reviews}
			rowKey={reviewKey}
		/>
	);
}

export interface ReviewDayTableSkeletonProps {
	"aria-label": string;
	timeLabel?: string;
	columns: readonly RecordTableColumn[];
	rows: number;
}

export function ReviewDayTableSkeleton({
	timeLabel = "Reviewed",
	columns,
	...skeleton
}: ReviewDayTableSkeletonProps) {
	return <RecordTableSkeleton {...skeleton} columns={[...leadColumns(timeLabel), ...columns]} />;
}

export interface ReviewItemCellProps {
	item: ItemRef;
	position?: number;
	total?: number;
	/**
	 * `false` names the item as plain text, for a list whose row opens one thing: the review's
	 * level links the item to its provider.
	 */
	linked?: boolean;
	children?: ReactNode;
	/**
	 * Tags about this review of the work, such as "Requested": on one line with its sequence
	 * ("Review 2"), so the two read together.
	 */
	tags?: ReactNode;
}

export function ReviewItemCell({
	item,
	position,
	total,
	linked = true,
	children,
	tags,
}: ReviewItemCellProps) {
	return (
		<TableCell className="align-top whitespace-normal">
			<span className="flex min-w-0 flex-col items-start gap-1">
				<ItemReference to={item.reference} level="placed" interactive={linked} />
				{children}
				<ReviewTags position={position} total={total} tags={tags} />
			</span>
		</TableCell>
	);
}

function ReviewTags({
	position,
	total,
	tags,
}: {
	position?: number;
	total?: number;
	tags?: ReactNode;
}) {
	if (!rendersContent(tags)) {
		return <ReviewOrdinalTag position={position} total={total} />;
	}
	return (
		<span className="flex flex-wrap items-center gap-1.5">
			<ReviewOrdinalTag position={position} total={total} />
			{tags}
		</span>
	);
}

export interface ReviewSawCellProps {
	saw: ReviewSaw;
}

/**
 * What the review saw, and nothing else: how many practices it reviewed on the first line, then how
 * they came out on the line under it, each outcome with its registry icon and tone and its count
 * ("8 practices", then "5 met · 2 not met").
 */
export function ReviewSawCell({ saw }: ReviewSawCellProps) {
	const outcomes = outcomeCounts(saw);
	return (
		<TableCell className="align-top whitespace-normal">
			<span className="flex min-w-0 flex-col items-start gap-1 text-sm">
				<span className="font-semibold">{practicesLabel(saw)}</span>
				{outcomes.length > 0 && (
					// Each outcome led by its own icon, apart by a gap rather than a dot, so the line can
					// wrap where the table is narrow without a wrapped line starting with a separator.
					<span className="flex min-w-0 flex-wrap items-center gap-x-3 gap-y-1">
						{outcomes.map(({ outcome, text }) => {
							const def = definitionFor(OUTCOME_DEFS, outcome);
							const Icon = def.icon;
							return (
								<span key={outcome} className="inline-flex items-center gap-1 whitespace-nowrap">
									<Icon
										aria-hidden
										className={cn("size-3.5 shrink-0", statusToneClass(def.badgeVariant))}
									/>
									{text}
								</span>
							);
						})}
					</span>
				)}
			</span>
		</TableCell>
	);
}
