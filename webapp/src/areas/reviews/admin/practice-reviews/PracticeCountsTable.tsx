import { Link } from "@tanstack/react-router";
import { ScanSearchIcon, TriangleAlertIcon } from "lucide-react";
import { useState } from "react";

import { cn } from "cn";
import type { ReviewPracticeCounts } from "@/api/types.gen";
import {
	RecordTable,
	type RecordTableColumn,
	RecordTableSkeleton,
} from "@/areas/reviews/practice-trace/RecordTable";
import { OPEN_ROW_BAR, PracticeTableRow } from "@/areas/reviews/vocabulary/PracticeTable";
import { RESULT_MARK_DEFS } from "@/areas/reviews/vocabulary/result-mark-defs";
import { InfoLines, InfoTip } from "@/components/patterns/content/InfoTip";
import { detailStackKey } from "@/components/patterns/details/drawer/detail-stack";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { FacetMultiSelect, type FacetOption } from "@/components/patterns/results/FacetMultiSelect";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { GroupPill } from "@/components/practice-vocabulary/GroupPill";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { OutcomeStrip } from "@/components/practice-vocabulary/OutcomeStrip";
import { Badge } from "@/components/ui/badge";
import { InlineLink } from "@/components/ui/inline-link";
import { TableCell, TableRow } from "@/components/ui/table";
import {
	exactCount,
	REVIEW_FIGURE_WITHHELD,
	shownFigure,
	type ShownSum,
	sumText,
} from "@/lib/small-counts";

import { OVERVIEW_TYPE } from "./overview-type-scale";
import {
	feedbackComposed,
	type PracticeTotals,
	practiceTotals,
	practiceTotalsNotes,
} from "./practice-totals";
import { needsALookFirst, PRACTICE_MARKER_DEFS, practiceMarker } from "./review-attention";
import { PRACTICE_MARKER_THRESHOLDS } from "./review-attention-thresholds";
import { practiceLevel } from "./review-levels";
import {
	familyCount,
	type OutcomeScope,
	resultSlots,
	type ReviewListTarget,
	scopeSearch,
	slotsTotal,
} from "./review-outcomes";
import type { ReviewRange } from "./review-range";
import type { ResultsSearch } from "./review-search";
import type { OverviewRegionState } from "./review-states";
import { ReviewListLink } from "./ReviewListLink";
import { ReviewSortSelect, type ReviewSortItem } from "./ReviewSortSelect";
import { type CurrentPractice, isTurnedOff, ShowTurnedOffSwitch } from "./ShowTurnedOffSwitch";

export interface PracticeCountsTableProps {
	state: OverviewRegionState;
	workspaceSlug?: string;
	scope?: OutcomeScope;
	/** The period carried when a practice opens its detail from the workspace snapshot. */
	summary?: ReviewRange;
	/**
	 * The workspace's practices, to tell which are turned off today; absent while they load, when
	 * none is hidden.
	 */
	practices: readonly CurrentPractice[] | undefined;
	/**
	 * The Group filter and the turned-off switch, held by the route so they live in the URL; the
	 * table keeps them itself when absent.
	 */
	filter?: PracticeCountsFilter;
}

export interface PracticeCountsFilter {
	groups: string[];
	showTurnedOff: boolean;
	/** The ordering; absent, the default, "Needs attention first". */
	sort?: PracticeSort;
	onChange: (
		patch: Partial<Pick<PracticeCountsFilter, "groups" | "showTurnedOff" | "sort">>,
	) => void;
}

/** The groups of the practices the table counts, as the Group filter offers them. */
function groupOptions(rows: readonly ReviewPracticeCounts[]): FacetOption[] {
	const options: FacetOption[] = [];
	for (const row of rows) {
		if (row.group !== null && !options.some((option) => option.value === row.group?.slug)) {
			options.push({ value: row.group.slug, label: row.group.name });
		}
	}
	return options;
}

const SKELETON_ROWS = 4;

/** The heads, each one line: the outcome's own word, and the long meaning in the head's (i). */
const NOT_MET = OUTCOME_DEFS.NOT_MET.label;
const MET = OUTCOME_DEFS.MET.label;
const DOES_NOT_APPLY = OUTCOME_DEFS.DOES_NOT_APPLY.label;
const COULD_NOT_DETERMINE = OUTCOME_DEFS.COULD_NOT_DETERMINE.label;
const MARKED_INCORRECT = RESULT_MARK_DEFS.INCORRECT;
const DELIVERED = "Feedback delivered";

/**
 * A count column: centred, head and figures alike, so each head stands right over its figures.
 * Every head may take two lines, so the six columns stay narrow and the table fits one page; its
 * (i) sits beside the words. A figure never wraps, so every row keeps one height. Stacked on a
 * narrow screen, the figures stay at the start of their line.
 */
const COUNT_COLUMN = "w-32 whitespace-normal text-center";
const COUNT_CELL = "text-start @2xl:text-center";

const { minimumResults, neverAppliesShare, oftenUndecidedShare } = PRACTICE_MARKER_THRESHOLDS;

/** How each column's count is reached, for its (i). */
const COLUMN_INFO = {
	results:
		"Every result about this practice in the range from operational reviews, such as scans, and from reviews of your teams: met, not met, does not apply and could not determine.",
	notMet: "The results of this practice whose outcome was not met, out of all its results.",
	doesNotApply: `The results where the practice did not apply to the work, out of all its results. From ${minimumResults} results, a practice where ${Math.round(neverAppliesShare * 100)}% or more do not apply is marked "${PRACTICE_MARKER_DEFS.NEVER_APPLIES.label}".`,
	couldNotDetermine: `The results where the review could not decide, out of all its results. From ${minimumResults} results, a practice where ${Math.round(oftenUndecidedShare * 100)}% or more could not be determined is marked "${PRACTICE_MARKER_DEFS.OFTEN_UNDECIDED.label}".`,
	markedIncorrect: `The results an admin marked incorrect, out of all its results. They keep their outcome too. ${MARKED_INCORRECT.note}`,
	feedbackDelivered:
		"The feedback about this practice that reached the developer, out of all the feedback composed about it in the range: delivered, waiting, withheld, rejected or failed. A piece replaced by a newer one is not counted, and in a practice's row neither is feedback from personal reviews.",
} as const;

export type PracticeSort = "ATTENTION" | "BUSIEST";

/** The orderings the table offers, the default first. */
export const PRACTICE_SORTS: readonly [ReviewSortItem<PracticeSort>, ReviewSortItem<PracticeSort>] =
	[
		{ value: "ATTENTION", label: "Needs attention first" },
		{ value: "BUSIEST", label: "Busiest first" },
	];

const TABLE_LABELS: Record<PracticeSort, string> = {
	ATTENTION: "Practices by priority",
	BUSIEST: "Practices, busiest first",
};

/**
 * A practice's row has no time to stand beside, so on a narrow screen its name heads the row and each
 * count, named by its column, takes a line of its own across the row.
 */
const STACKED_FULL_WIDTH =
	"@max-2xl:[&>td]:col-span-2! @max-2xl:[&>td]:col-start-1! @max-2xl:[&>td]:row-span-1!";

export function PracticeCountsTable({
	state,
	workspaceSlug,
	scope,
	summary,
	practices,
	filter,
}: PracticeCountsTableProps) {
	const [ownGroups, setOwnGroups] = useState<string[]>([]);
	const [ownShowTurnedOff, setOwnShowTurnedOff] = useState(false);
	const [ownSort, setOwnSort] = useState<PracticeSort>("ATTENTION");
	const sort = filter ? (filter.sort ?? "ATTENTION") : ownSort;
	const tableLabel = TABLE_LABELS[sort];
	const groups = filter?.groups ?? ownGroups;
	const showTurnedOff = filter?.showTurnedOff ?? ownShowTurnedOff;
	const setGroups = (next: string[]) =>
		filter ? filter.onChange({ groups: next }) : setOwnGroups(next);
	const setShowTurnedOff = (next: boolean) =>
		filter ? filter.onChange({ showTurnedOff: next }) : setOwnShowTurnedOff(next);
	const setSort = (next: PracticeSort) =>
		filter ? filter.onChange({ sort: next }) : setOwnSort(next);
	// Another range's empty answer, standing in while this one loads, says nothing about this one:
	// the rows wait in their shape instead of claiming the range is empty.
	const recorded =
		state.status === "ready" && !(state.stale && state.overview.practices.length === 0)
			? state.overview.practices
			: undefined;
	const options = groupOptions(recorded ?? []);
	// A group this range has no row of cannot be shown or cleared in the facet, so it filters nothing.
	const activeGroups = groups.filter((group) => options.some((option) => option.value === group));
	const inGroups = recorded?.filter(
		(counts) =>
			activeGroups.length === 0 ||
			(counts.group !== null && activeGroups.includes(counts.group.slug)),
	);
	const turnedOff = (inGroups ?? []).filter((counts) =>
		isTurnedOff(counts.practiceSlug, practices),
	).length;
	const filtered = inGroups?.filter(
		(counts) => showTurnedOff || !isTurnedOff(counts.practiceSlug, practices),
	);
	const ordered = filtered && sort === "ATTENTION" ? needsALookFirst(filtered) : filtered;
	const shown = summary === undefined ? ordered : ordered?.slice(0, 5);
	// The tiles' own figures under the rows, and a line wherever the rows add up to something else.
	const totals =
		summary === undefined && state.status === "ready" && shown
			? practiceTotals(state.overview, shown)
			: undefined;
	const notes = totals ? practiceTotalsNotes(totals) : [];
	const links =
		workspaceSlug !== undefined && scope && state.status === "ready" && !state.stale
			? { workspaceSlug, scope }
			: undefined;
	const columns: readonly RecordTableColumn[] = [
		{
			label: "Practice",
			className: summary === undefined ? undefined : "@2xl:min-w-56 @2xl:w-2/5",
		},
		// Six columns of counts, each head at most two lines; the practice's name takes the rest.
		{
			label: "Results",
			className: COUNT_COLUMN,
			info: <ColumnInfo label="Results">{COLUMN_INFO.results}</ColumnInfo>,
		},
		...(summary === undefined ? [] : [{ label: MET, className: COUNT_COLUMN }]),
		{
			label: NOT_MET,
			className: COUNT_COLUMN,
			info: <ColumnInfo label={NOT_MET}>{COLUMN_INFO.notMet}</ColumnInfo>,
		},
		{
			label: DOES_NOT_APPLY,
			className: COUNT_COLUMN,
			info: <ColumnInfo label={DOES_NOT_APPLY}>{COLUMN_INFO.doesNotApply}</ColumnInfo>,
		},
		{
			label: COULD_NOT_DETERMINE,
			className: COUNT_COLUMN,
			info: <ColumnInfo label={COULD_NOT_DETERMINE}>{COLUMN_INFO.couldNotDetermine}</ColumnInfo>,
		},
		{
			label: MARKED_INCORRECT.label,
			className: COUNT_COLUMN,
			info: <ColumnInfo label={MARKED_INCORRECT.label}>{COLUMN_INFO.markedIncorrect}</ColumnInfo>,
		},
		{
			label: DELIVERED,
			className: COUNT_COLUMN,
			info: <ColumnInfo label={DELIVERED}>{COLUMN_INFO.feedbackDelivered}</ColumnInfo>,
		},
		...(summary === undefined ? [{ label: "Open", srOnly: true, className: "w-32" }] : []),
	];
	if (recorded?.length === 0) {
		return (
			<EmptyState
				icon={<ScanSearchIcon />}
				title="No practice figures in this range"
				description="Practices appear here once an operational review, such as a scan, or a review of your team records a result about them. Personal reviews are not counted."
			/>
		);
	}
	return (
		<div className="space-y-3">
			{summary === undefined && (
				<div
					role="group"
					aria-label="Practice filters"
					className="flex flex-wrap items-center gap-2"
				>
					<FacetMultiSelect
						title="Group"
						options={options}
						selected={groups}
						onChange={setGroups}
						disabled={recorded === undefined}
						emptyLabel="No groups in this range"
					/>
					<ShowTurnedOffSwitch
						checked={showTurnedOff}
						onCheckedChange={setShowTurnedOff}
						hidden={turnedOff}
					/>
					<div className="ml-auto">
						<ReviewSortSelect
							items={PRACTICE_SORTS}
							value={sort}
							onChange={(next) => setSort(next ?? "ATTENTION")}
						/>
					</div>
				</div>
			)}
			{shown ? (
				<RecordTable
					aria-label={tableLabel}
					columns={columns}
					rows={shown}
					rowKey={(counts) => counts.practiceSlug}
					renderRow={(counts) =>
						summary === undefined ? (
							<PracticeCountsRow counts={counts} links={links} />
						) : (
							<PracticeSummaryRow counts={counts} links={links} range={summary} />
						)
					}
					empty={
						<span className="text-muted-foreground">
							{summary
								? "No practice needs a look in this range."
								: "No practice in this range matches these filters."}
						</span>
					}
					totals={totals && <TotalsRow totals={totals} links={links} />}
					footer={
						<>
							{notes.length > 0 && <TotalsNotes notes={notes} />}
							<StackedColumnInfo />
						</>
					}
					stale={state.status === "ready" && state.stale}
				/>
			) : (
				<RecordTableSkeleton aria-label={tableLabel} columns={columns} rows={SKELETON_ROWS} />
			)}
		</div>
	);
}

/** A count, muted when there is none of it; with `of`, out of that whole: "19 of 89". */
function Count({ value, of }: { value: ShownSum; of?: ShownSum }) {
	if (value.missing > 0) {
		return <span className={cn("whitespace-normal", OVERVIEW_TYPE.meta)}>{sumText(value)}</span>;
	}
	const whole = of === undefined ? undefined : exactCount(of);
	return (
		<span className={cn(value.count === 0 && "text-muted-foreground")}>
			{value.count}
			{whole !== undefined && whole > 0 && (
				<span className="text-muted-foreground"> of {whole}</span>
			)}
		</span>
	);
}

/** The cells of columns that the server withholds together: one cell that says so once. */
function WithheldCells({ columns }: { columns: number }) {
	return (
		<TableCell colSpan={columns} data-label="Counts" className={cn(COUNT_CELL, OVERVIEW_TYPE.meta)}>
			{REVIEW_FIGURE_WITHHELD}
		</TableCell>
	);
}

/** How many columns count results, before the one that counts feedback. */
const RESULT_COLUMNS = 5;

interface CountLinks {
	workspaceSlug: string;
	scope: OutcomeScope;
}
type CountCell = [label: string, value: ShownSum, of?: ShownSum];

const resultCountFilters: Partial<
	Record<string, Partial<Pick<ResultsSearch, "outcome" | "markedIncorrect">>>
> = {
	[MET]: { outcome: ["MET"] },
	[NOT_MET]: { outcome: ["NOT_MET"] },
	[DOES_NOT_APPLY]: { outcome: ["DOES_NOT_APPLY"] },
	[COULD_NOT_DETERMINE]: { outcome: ["COULD_NOT_DETERMINE"] },
	[MARKED_INCORRECT.label]: { markedIncorrect: true },
};

function countTarget(label: string, scope: OutcomeScope): ReviewListTarget {
	const search = scopeSearch(scope);
	return label === DELIVERED
		? { list: "feedback", search: { ...search, state: ["DELIVERED"] } }
		: { list: "results", search: { ...search, ...resultCountFilters[label] } };
}

/** The six counts of a row or of the totals, in the order of the columns. */
function CountCells({
	results,
	feedback,
	className,
	links,
	met,
}: Pick<PracticeTotals, "results" | "feedback"> & {
	className?: string;
	links?: CountLinks;
	met?: ShownSum;
}) {
	const resultColumns = met === undefined ? RESULT_COLUMNS : RESULT_COLUMNS + 1;
	if (results === null && feedback === null) {
		return <WithheldCells columns={resultColumns + 1} />;
	}
	const cells: CountCell[] = [];
	if (results !== null) {
		cells.push(
			["Results", results.total],
			...(met === undefined ? [] : [[MET, met, results.total] satisfies CountCell]),
			[NOT_MET, results.notMet, results.total],
			[DOES_NOT_APPLY, results.doesNotApply, results.total],
			[COULD_NOT_DETERMINE, results.couldNotDetermine, results.total],
			[MARKED_INCORRECT.label, results.markedIncorrect, results.total],
		);
	}
	if (feedback !== null) {
		cells.push([DELIVERED, feedback.delivered, feedback.composed]);
	}
	const drawn = cells.map(([label, value, of]) => {
		const count = <Count value={value} of={of} />;
		return (
			<TableCell key={label} numeric data-label={label} className={cn(COUNT_CELL, className)}>
				{links && value.missing === 0 ? (
					<InlineLink
						tone="count"
						render={
							<ReviewListLink
								workspaceSlug={links.workspaceSlug}
								destination={countTarget(label, links.scope)}
							/>
						}
					>
						{count}
						<span className="sr-only"> {label.toLowerCase()}</span>
					</InlineLink>
				) : (
					count
				)}
			</TableCell>
		);
	});
	return (
		<>
			{results === null && <WithheldCells columns={resultColumns} />}
			{drawn}
			{feedback === null && <WithheldCells columns={1} />}
		</>
	);
}

/**
 * The last row: every practice of the range, filtered or not, in the figures the tiles above show,
 * so the table and the tiles say the same.
 */
function TotalsRow({ totals, links }: { totals: PracticeTotals; links?: CountLinks }) {
	return (
		<TableRow variant="static" className={STACKED_FULL_WIDTH}>
			<TableCell className="font-semibold">All practices</TableCell>
			<CountCells
				results={totals.results}
				feedback={totals.feedback}
				className="font-semibold"
				links={links}
			/>
			<TableCell />
		</TableRow>
	);
}

/** Why the rows add up to something other than the totals, under the table. */
function TotalsNotes({ notes }: { notes: readonly string[] }) {
	return (
		<div className={cn("space-y-1 border-t px-3 py-2", OVERVIEW_TYPE.note)}>
			{notes.map((note) => (
				<p key={note}>{note}</p>
			))}
		</div>
	);
}

/**
 * Every column's (i) in one, for the stacked layout: there the heads are hidden, so their (i)
 * cannot be reached, and the thresholds behind a marker are only said there.
 */
function StackedColumnInfo() {
	const label = "How the counts are reached";
	return (
		<div
			className={cn("flex items-center gap-1 border-t px-3 py-2 @2xl:hidden", OVERVIEW_TYPE.note)}
		>
			{label}
			<InfoTip label={label}>
				<InfoLines
					lines={[
						{ term: "Results", text: COLUMN_INFO.results },
						{ term: NOT_MET, text: COLUMN_INFO.notMet },
						{ term: DOES_NOT_APPLY, text: COLUMN_INFO.doesNotApply },
						{ term: COULD_NOT_DETERMINE, text: COLUMN_INFO.couldNotDetermine },
						{ term: MARKED_INCORRECT.label, text: COLUMN_INFO.markedIncorrect },
						{ term: DELIVERED, text: COLUMN_INFO.feedbackDelivered },
					]}
				/>
			</InfoTip>
		</div>
	);
}

/** A column head's (i): how its count is reached, opened by hover, a press or a tap. */
function ColumnInfo({ label, children }: { label: string; children: string }) {
	return (
		<InfoTip label={`How ${label} is counted`} className="font-normal">
			<p>{children}</p>
		</InfoTip>
	);
}

/**
 * The one marker a practice earns, beside its name on the same line, its reason with the numbers
 * read out and on hover.
 */
function Marker({ counts }: { counts: ReviewPracticeCounts }) {
	const found = practiceMarker(counts.results);
	if (found === undefined) {
		return null;
	}
	const def = PRACTICE_MARKER_DEFS[found.marker];
	const reason = def.reason(found.count, found.whole);
	return (
		<Badge variant="outline" title={reason} data-marker={found.marker} className="shrink-0">
			<TriangleAlertIcon aria-hidden />
			{def.label}
			<span className="sr-only">. {reason}</span>
		</Badge>
	);
}

/** A practice's counts as the cells draw them; a withheld row has neither. */
function rowCounts({
	results,
	resultsMarkedIncorrect,
	feedback,
}: ReviewPracticeCounts): Pick<PracticeTotals, "results" | "feedback"> {
	return {
		results: results && {
			total: slotsTotal(resultSlots(results)),
			notMet: shownFigure(results.notMet),
			doesNotApply: shownFigure(results.doesNotApply),
			couldNotDetermine: shownFigure(results.couldNotDetermine),
			markedIncorrect: shownFigure(resultsMarkedIncorrect),
		},
		feedback: feedback && {
			delivered: familyCount(feedback, "DELIVERED"),
			composed: feedbackComposed(feedback),
		},
	};
}

function PracticeCountsRow({
	counts,
	links,
}: {
	counts: ReviewPracticeCounts;
	links?: CountLinks;
}) {
	return (
		<PracticeTableRow
			className={STACKED_FULL_WIDTH}
			link={{
				text: "Open practice",
				name: counts.practiceName,
				render: <DetailStackLink entry={practiceLevel(counts.practiceSlug)} single />,
			}}
		>
			<TableCell className={cn(OPEN_ROW_BAR, "@2xl:w-full @2xl:max-w-0")}>
				<span className="flex min-w-0 items-center gap-2">
					{counts.group !== null && (
						<GroupPill
							size="sm"
							slug={counts.group.slug}
							name={counts.group.name}
							icon={counts.group.icon}
							color={counts.group.color}
							srLabel
						/>
					)}
					<span className="min-w-0 font-semibold wrap-anywhere whitespace-normal">
						{counts.practiceName}
					</span>
					<Marker counts={counts} />
				</span>
			</TableCell>
			<CountCells
				{...rowCounts(counts)}
				links={links && { ...links, scope: { ...links.scope, practiceSlug: counts.practiceSlug } }}
			/>
		</PracticeTableRow>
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
