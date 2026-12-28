import { Link } from "@tanstack/react-router";

import { ScanSearchIcon } from "lucide-react";
import type { ReviewPracticeCounts } from "@/api/types.gen";
import { detailStackKey } from "@/components/patterns/details/drawer/detail-stack";

import { RecordTable, RecordTableSkeleton } from "@/areas/reviews/practice-trace/RecordTable";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { OutcomeStrip } from "@/components/practice-vocabulary/OutcomeStrip";
import { InlineLink } from "@/components/ui/inline-link";
import { TableCell, TableRow } from "@/components/ui/table";
import { shownFigure } from "@/lib/small-counts";

import {
	CountCells,
	type CountLinks,
	Marker,
	PRACTICE_COUNT_COLUMNS,
	COUNT_COLUMN,
	type PracticeCountsTableProps,
	rowCounts,
	STACKED_FULL_WIDTH,
} from "./PracticeCountsTable";
import { needsALookFirst } from "./review-attention";
import { practiceLevel } from "./review-levels";
import { resultSlots } from "./review-outcomes";
import type { ReviewRange } from "./review-range";
import { ReviewListLink } from "./ReviewListLink";
import { isTurnedOff } from "./ShowTurnedOffSwitch";

export function WorkspacePracticeCounts({
	state,
	workspaceSlug,
	scope,
	practices,
	range,
	feedbackSupported,
}: Omit<PracticeCountsTableProps, "filter"> & { range: ReviewRange; feedbackSupported: boolean }) {
	const [practice, results, ...otherColumns] = PRACTICE_COUNT_COLUMNS;
	const columns = [
		{ ...practice, label: "Practice", className: "@2xl:min-w-56 @2xl:w-2/5" },
		{ ...results, label: "Results" },
		{ label: OUTCOME_DEFS.MET.label, className: COUNT_COLUMN },
		...otherColumns.filter(
			({ label }) => label !== "Open" && (feedbackSupported || label !== "Feedback delivered"),
		),
	];
	const ariaLabel = "Practices by priority";
	if (state.status !== "ready" || (state.stale && state.overview.practices.length === 0)) {
		return <RecordTableSkeleton aria-label={ariaLabel} columns={columns} rows={4} />;
	}
	if (state.overview.practices.length === 0) {
		return (
			<EmptyState
				icon={<ScanSearchIcon />}
				title="No practice figures in this range"
				description="Practices appear here once reviews record results about them."
			/>
		);
	}
	const rows = needsALookFirst(
		state.overview.practices.filter(({ practiceSlug }) => !isTurnedOff(practiceSlug, practices)),
	).slice(0, 5);
	const links =
		workspaceSlug !== undefined && scope !== undefined && !state.stale
			? { workspaceSlug, scope }
			: undefined;
	return (
		<RecordTable
			aria-label={ariaLabel}
			columns={columns}
			rows={rows}
			rowKey={({ practiceSlug }) => practiceSlug}
			renderRow={(counts) => (
				<PracticeSummaryRow
					counts={counts}
					links={links}
					range={range}
					feedbackSupported={feedbackSupported}
				/>
			)}
			empty={<span className="text-muted-foreground">No practice needs a look in this range.</span>}
			stale={state.stale}
		/>
	);
}

function PracticeSummaryRow({
	counts,
	links,
	range,
	feedbackSupported,
}: {
	counts: ReviewPracticeCounts;
	links?: CountLinks;
	range: ReviewRange;
	feedbackSupported: boolean;
}) {
	const scope = links && { ...links.scope, practiceSlug: counts.practiceSlug };
	return (
		<TableRow variant="static" className={STACKED_FULL_WIDTH}>
			<TableCell className="space-y-2 whitespace-normal @2xl:min-w-56">
				{links ? (
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/admin/practices/reviews/overview"
								params={{ workspaceSlug: links.workspaceSlug }}
								search={{ range, detail: [detailStackKey(practiceLevel(counts.practiceSlug))] }}
							/>
						}
						className="wrap-break-word"
					>
						<span className="font-semibold">{counts.practiceName}</span>
					</InlineLink>
				) : (
					<span className="font-semibold wrap-break-word">{counts.practiceName}</span>
				)}
				<div>
					<Marker counts={counts} />
				</div>
				{counts.results !== null && (
					<OutcomeStrip
						label={`${counts.practiceName} results by outcome`}
						legendClassName="@2xl:hidden"
						slots={resultSlots(counts.results, scope).map((slot) => ({
							...slot,
							label: slot.def.label.toLowerCase(),
							link: links && slot.target && (
								<ReviewListLink workspaceSlug={links.workspaceSlug} destination={slot.target} />
							),
						}))}
					/>
				)}
			</TableCell>
			<CountCells
				{...rowCounts(counts)}
				met={shownFigure(counts.results?.met ?? null)}
				showFeedback={feedbackSupported}
				className="@2xl:align-middle!"
				links={links && scope && { ...links, scope }}
			/>
		</TableRow>
	);
}
