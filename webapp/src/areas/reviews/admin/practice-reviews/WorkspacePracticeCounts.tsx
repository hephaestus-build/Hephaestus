import { Link } from "@tanstack/react-router";

import type { ReviewPracticeCounts } from "@/api/types.gen";
import { detailStackKey } from "@/components/patterns/details/drawer/detail-stack";
import { OutcomeStrip } from "@/components/practice-vocabulary/OutcomeStrip";
import { InlineLink } from "@/components/ui/inline-link";
import { TableCell, TableRow } from "@/components/ui/table";
import { shownFigure } from "@/lib/small-counts";

import {
	CountCells,
	type CountLinks,
	Marker,
	PracticeCountsTable,
	type PracticeCountsTableProps,
	rowCounts,
	STACKED_FULL_WIDTH,
} from "./PracticeCountsTable";
import { practiceLevel } from "./review-levels";
import { resultSlots } from "./review-outcomes";
import type { ReviewRange } from "./review-range";
import { ReviewListLink } from "./ReviewListLink";

export function WorkspacePracticeCounts({
	range,
	...props
}: Omit<PracticeCountsTableProps, "summary"> & { range: ReviewRange }) {
	return (
		<PracticeCountsTable
			{...props}
			summary={(counts, links) => (
				<PracticeSummaryRow counts={counts} links={links} range={range} />
			)}
		/>
	);
}

function PracticeSummaryRow({
	counts,
	links,
	range,
}: {
	counts: ReviewPracticeCounts;
	links?: CountLinks;
	range: ReviewRange;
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
				links={links && scope && { ...links, scope }}
			/>
		</TableRow>
	);
}
