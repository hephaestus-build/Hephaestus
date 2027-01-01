import { CircleAlertIcon } from "lucide-react";
import { definitionFor } from "@/components/patterns/status/status-def";
import { CitationLocation } from "@/integrations/citations/CitationLocation";
import { ItemScope } from "@/integrations/items/ItemReference";
import {
	describeText,
	referenceScope,
	emptyScope,
	type RefIndex,
} from "@/integrations/items/ladder";

import type { ReviewProblem } from "@/api/types.gen";
import {
	RecordDayTable,
	type RecordTableColumn,
	RecordTimeCell,
} from "@/areas/reviews/practice-trace/RecordTable";
import { ReviewItemCell } from "@/areas/reviews/practice-trace/ReviewDayTable";
import { PracticeTableRow } from "@/areas/reviews/vocabulary/PracticeTable";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { SEVERITY_DEFS } from "@/components/practice-vocabulary/severity-defs";
import { StatusLabel } from "@/components/practice-vocabulary/StatusTooltip";
import { TableCell } from "@/components/ui/table";
import { useNow } from "@/hooks/use-now";
import { formatDayTime } from "@/lib/dates";

import { citationLocation, citationSide } from "@/areas/reviews/vocabulary/citation-place";
import { ResultExceptions } from "./CheckRows";
import { RecordChecks, type RecordChecksStatus, type RecordChecksWords } from "./RecordChecks";
import { RecordRowActions, ROW_ACTIONS_COLUMN, ROW_OPEN_COLUMN } from "./RecordRowActions";
import { problemLevel } from "./review-levels";
import { ReviewPracticeName } from "./ReviewPracticeLink";
import { useTracked } from "./use-tracked";

export type ProblemRowsState =
	| Exclude<RecordChecksStatus, { status: "ready" }>
	| { status: "ready"; problems: ReviewProblem[] };

const LIST_LABEL = "Problems";

export const PROBLEM_COLUMNS: readonly RecordTableColumn[] = [
	{ label: "Recorded", className: "w-24 whitespace-nowrap" },
	{ label: "Problem" },
	// An item reference measures its own width, so its column needs one from here.
	{ label: "Work", className: "w-96" },
	ROW_ACTIONS_COLUMN,
	ROW_OPEN_COLUMN,
];

const PROBLEM_WORDS: RecordChecksWords = {
	errorTitle: "We could not load problems",
	icon: CircleAlertIcon,
	emptyTitle: "No problems listed",
	filteredTitle: "No problems match these filters",
	emptyDescription:
		"You can see problems from operational reviews and reviews of teams you belong to. Personal reviews stay off this list.",
	filteredNote: "Personal reviews stay off this list.",
};

const HIDDEN_SUMMARY = "Details hidden";

export interface ProblemRowsProps {
	state: ProblemRowsState;
	/** Placeholder rows after the problems while the next page loads. */
	loadingMore?: number;
}

export function ProblemRows({ state, loadingMore }: ProblemRowsProps) {
	const rows = state.status === "ready" ? state.problems : [];
	const references = rows.map(({ item }) => item.reference);
	const scope = referenceScope(references);
	return (
		<ItemScope items={references}>
			<RecordChecks
				state={state}
				aria-label={LIST_LABEL}
				columns={PROBLEM_COLUMNS}
				words={PROBLEM_WORDS}
			>
				{(empty) => (
					<RecordDayTable
						aria-label={LIST_LABEL}
						columns={PROBLEM_COLUMNS}
						rows={rows}
						dateOf={(problem) => problem.recordedAt}
						rowKey={(problem) => problem.id}
						renderRow={(problem) => <ProblemRow problem={problem} scope={scope} />}
						empty={empty}
						loadingMore={loadingMore}
					/>
				)}
			</RecordChecks>
		</ItemScope>
	);
}

function placeOf(problem: ReviewProblem) {
	const { sourceKind, path, startLine, endLine, side } = problem;
	if (sourceKind === null || path === null) {
		return;
	}
	const place = { sourceKind, path, startLine, endLine, side };
	const location = citationLocation(place);
	if (location === undefined) {
		return;
	}
	return { location, before: side === "OLD" ? citationSide(place) : undefined };
}

export interface ProblemRowProps {
	problem: ReviewProblem;
	scope?: RefIndex;
}

export function ProblemRow({ problem, scope = emptyScope }: ProblemRowProps) {
	const today = new Date(useNow());
	const tracked = useTracked({ kind: "check", id: problem.checkId });
	const summary = problem.evidenceHidden ? HIDDEN_SUMMARY : problem.summary;
	const place = placeOf(problem);
	const work = describeText(problem.item.reference, "placed", undefined, scope);
	const name = `${summary}, ${problem.practiceName}, ${work}, ${formatDayTime(problem.recordedAt, today)}`;
	return (
		<PracticeTableRow
			link={{
				text: "Open problem",
				name,
				render: <DetailStackLink entry={problemLevel(problem.id)} single />,
			}}
			variant={tracked ? "highlighted" : undefined}
			action={
				<RecordRowActions
					record={{ kind: "check", id: problem.checkId }}
					reviewId={problem.reviewId}
					name={`problem ${name}`}
				/>
			}
		>
			<RecordTimeCell
				status={definitionFor(SEVERITY_DEFS, problem.severity)}
				at={problem.recordedAt}
				statusTooltip={false}
			/>
			<TableCell className="align-top whitespace-normal">
				<span className="flex min-w-0 flex-col items-start gap-1.5">
					<span
						className={
							problem.evidenceHidden
								? "text-sm text-muted-foreground"
								: "max-w-md text-sm font-semibold break-words"
						}
					>
						{summary}
					</span>
					<span className="flex max-w-full flex-wrap items-center gap-x-2 gap-y-1 text-xs text-muted-foreground">
						<ReviewPracticeName practiceName={problem.practiceName} group={problem.group} />
						{/* In words too: the time column's glyph names it only on hover. */}
						<StatusLabel def={definitionFor(SEVERITY_DEFS, problem.severity)} className="text-xs" />
						{place !== undefined && (
							<CitationLocation reference={problem.item.reference} location={place.location} />
						)}
						{place?.before !== undefined && <span>{place.before}</span>}
					</span>
					<ResultExceptions check={problem} />
				</span>
			</TableCell>
			<ReviewItemCell item={problem.item} linked={false} />
		</PracticeTableRow>
	);
}
