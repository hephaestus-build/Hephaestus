import type { ReactNode } from "react";

import { cn } from "cn";
import {
	RecordDayTable,
	type RecordTableColumn,
	RecordTableSkeleton,
} from "@/components/patterns/results/RecordTable";
import { statusToneClass } from "@/components/patterns/status/status-def";

import { TableCell } from "@/components/ui/table";

import { checkCounts, checksLabel, type ReviewSaw } from "@/modules/reviews/runs/review-saw";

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

export interface ReviewSawCellProps {
	saw: ReviewSaw;
}

/**
 * What the review saw, and nothing else: how many checks it made on the first line, then how they
 * came out on the line under it, each with its icon, its tone and its count ("8 checks", then
 * "5 met · 2 not met").
 */
export function ReviewSawCell({ saw }: ReviewSawCellProps) {
	const counts = checkCounts(saw.checks);
	return (
		<TableCell className="align-top whitespace-normal">
			<span className="flex min-w-0 flex-col items-start gap-1 text-sm">
				<span className="font-semibold">{checksLabel(saw)}</span>
				{counts.length > 0 && (
					// Each count led by its own icon, apart by a gap rather than a dot, so the line can
					// wrap where the table is narrow without a wrapped line starting with a separator.
					<span className="flex min-w-0 flex-wrap items-center gap-x-3 gap-y-1">
						{counts.map(({ key, def, text }) => {
							const Icon = def.icon;
							return (
								<span key={key} className="inline-flex items-center gap-1 whitespace-nowrap">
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
