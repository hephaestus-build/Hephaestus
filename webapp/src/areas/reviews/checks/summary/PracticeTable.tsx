import type { ReactNode } from "react";

import { cn } from "cn";
import type { PracticeStanding, TrendSupport } from "@/api/types.gen";
import { TableCell, TableHead } from "@/components/ui/table";

import type { SortDirection } from "@/areas/reviews/vocabulary/practice-group-list-order";
import type { StandingScope } from "@/areas/reviews/vocabulary/practice-group-standing-defs";
import type { TrendDirection } from "@/areas/reviews/vocabulary/practice-trend-defs";
import type { StandingBasis } from "@/areas/reviews/vocabulary/standing-basis-defs";
import { StandingBadge, TrendNote } from "@/areas/reviews/vocabulary/StandingBadge";
import { StandingBasisNote } from "@/areas/reviews/vocabulary/StandingBasisNote";
import {
	OPEN_ROW_BAR,
	type PracticeTableBody,
	PracticeTableFrame,
	STACKED,
} from "@/components/patterns/results/RecordRow";

export interface PracticeTableHead {
	label: ReactNode;
	span?: number;
}

/** Standing, the subject and the row's link: the columns every practice table has. */
const FIXED_COLUMNS = 3;

const NO_HEADS: readonly PracticeTableHead[] = [];

export interface PracticeTableProps<TRow> extends PracticeTableBody<TRow> {
	/**
	 * The table sorts by standing only; the caller orders `rows` under it and the Standing header
	 * shows it.
	 */
	sort: SortDirection;
	/** Called with the sort a press on the Standing header asks for. */
	onSortChange: (sort: SortDirection) => void;
	/**
	 * Heads between Standing and the subject column, each over `span` columns (one by default); a
	 * row renders the matching cells itself.
	 */
	heads?: readonly PracticeTableHead[];
	/** "Practice", "Practice group". */
	subjectHead: string;
	/** An (i) beside the subject's heading that says what the subject is, for a page that says it nowhere else. */
	subjectInfo?: ReactNode;
	/**
	 * One `PracticeTableRow` per row: `StandingCell`, the cells under `heads`, `SubjectCell`; the
	 * row draws its own link at its end.
	 */
	renderRow: (row: TRow) => ReactNode;
	/**
	 * Sections under the rows in the same table, given the table's column count so a row of theirs
	 * can span it: a fold's toggle row and its rows line up with the columns above by construction.
	 */
	sections?: (columns: number) => ReactNode;
}

/** Practices or practice groups by standing: Standing, the subject, then the row's link. */
export function PracticeTable<TRow>({
	sort,
	onSortChange,
	heads = NO_HEADS,
	subjectHead,
	subjectInfo,
	sections,
	...body
}: PracticeTableProps<TRow>) {
	const columns = heads.reduce((sum, head) => sum + (head.span ?? 1), FIXED_COLUMNS);
	return (
		<PracticeTableFrame
			{...body}
			tableClassName={STACKED}
			columns={columns}
			sections={sections?.(columns)}
			head={
				<>
					<TableHead
						data-standing-sort
						scope="col"
						sort={{
							direction: sort,
							onToggle: () => onSortChange(sort === "asc" ? "desc" : "asc"),
						}}
						className="w-60"
					>
						Standing
					</TableHead>
					{heads.map((head, index) => (
						<TableHead key={index} colSpan={head.span}>
							{head.label}
						</TableHead>
					))}
					<TableHead>
						{subjectInfo === undefined ? (
							subjectHead
						) : (
							// The words in the foreground, as the Standing head's are; the (i) keeps its own tone.
							<span className="inline-flex items-center gap-1">
								<span className="text-foreground">{subjectHead}</span>
								{subjectInfo}
							</span>
						)}
					</TableHead>
					<TableHead className="w-32">
						<span className="sr-only">Open</span>
					</TableHead>
				</>
			}
		/>
	);
}

export interface StandingCellProps {
	standing: PracticeStanding["standing"];
	direction?: TrendDirection;
	support?: TrendSupport;
	scope: StandingScope;
	/** What the standing was read from; earlier reviews are said under the badge. */
	basis?: StandingBasis | null;
}

/** The standing badge with the trend under it, and under both whether it rests on earlier reviews. */
export function StandingCell({ standing, direction, support, scope, basis }: StandingCellProps) {
	return (
		<TableCell className={cn(OPEN_ROW_BAR, "whitespace-normal")}>
			<div className="flex min-w-0 flex-col items-start gap-1.5">
				{/* A little more room between the standing and its trend, so the two read as two facts;
				    the note on earlier reviews keeps its own spacing. */}
				<span className="flex flex-col items-start gap-2.5">
					<span className="inline-flex max-w-full">
						<StandingBadge standing={standing} scope={scope} support={support} />
					</span>
					<span className="inline-flex max-w-full">
						<TrendNote direction={direction} support={support} scope={scope} />
					</span>
				</span>
				<StandingBasisNote basis={basis} />
			</div>
		</TableCell>
	);
}
