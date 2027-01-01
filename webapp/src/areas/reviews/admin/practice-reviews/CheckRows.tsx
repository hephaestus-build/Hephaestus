import { ScanSearchIcon } from "lucide-react";
import { definitionFor } from "@/components/patterns/status/status-def";
import { ItemScope } from "@/integrations/items/ItemReference";

import type { ReviewCheck } from "@/api/types.gen";
import {
	RecordDayTable,
	RecordGroupedTable,
	type RecordTableColumn,
	RecordTimeCell,
} from "@/areas/reviews/practice-trace/RecordTable";
import { ReviewItemCell } from "@/areas/reviews/practice-trace/ReviewDayTable";
import { CHECK_MARK_DEFS } from "@/areas/reviews/vocabulary/check-mark-defs";
import { ClaimCurrentnessBadge } from "@/areas/reviews/vocabulary/ClaimCurrentness";
import { PracticeTableRow } from "@/areas/reviews/vocabulary/PracticeTable";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { checkSummaryText } from "@/components/practice-vocabulary/check-summary";
import { OUTCOME_DEFS, problemCount } from "@/components/practice-vocabulary/outcome-defs";
import { SEVERITY_DEFS } from "@/components/practice-vocabulary/severity-defs";
import { StatusLabel } from "@/components/practice-vocabulary/StatusTooltip";
import { TableCell } from "@/components/ui/table";
import { useNow } from "@/hooks/use-now";
import { formatDayTime } from "@/lib/dates";

import { RecordChecks, type RecordChecksStatus, type RecordChecksWords } from "./RecordChecks";
import { RecordRowActions, ROW_ACTIONS_COLUMN, ROW_OPEN_COLUMN } from "./RecordRowActions";
import { checkLevel } from "./review-levels";
import { ResultOriginNote, checkOutcomeDef } from "./ReviewBadges";
import { ReviewPracticeName } from "./ReviewPracticeLink";
import { useTracked } from "./use-tracked";

/** See `FeedbackReviewChecksState`: a filtered empty state has to carry the way out of itself. */
export type CheckRowsState =
	| Exclude<RecordChecksStatus, { status: "ready" }>
	| { status: "ready"; checks: ReviewCheck[] };

export interface CheckRowsProps {
	state: CheckRowsState;
	/**
	 * `false` for an order other than time, such as "Most actionable first": the rows then sit in one
	 * body and each names its own day, since headings per day would repeat a day each time it came
	 * back.
	 */
	byDay?: boolean;
	/** Placeholder rows after the checks while the next page loads. */
	loadingMore?: number;
}

const LIST_LABEL = "Checks";

export const RESULT_COLUMNS: readonly RecordTableColumn[] = [
	{ label: "Recorded", className: "w-24 whitespace-nowrap" },
	{ label: "Check" },
	// An item reference measures its own width, so its column needs one from here.
	{ label: "Work", className: "w-96" },
	ROW_ACTIONS_COLUMN,
	ROW_OPEN_COLUMN,
];

const CHECK_WORDS: RecordChecksWords = {
	errorTitle: "We could not load checks",
	icon: ScanSearchIcon,
	emptyTitle: "No checks listed",
	filteredTitle: "No checks match these filters",
	emptyDescription:
		"You can see checks from operational reviews and reviews of teams you belong to. Personal reviews stay off this list.",
	filteredNote: "Personal reviews stay off this list.",
};

export function CheckRows({ state, byDay = true, loadingMore }: CheckRowsProps) {
	const rows = state.status === "ready" ? state.checks : [];
	return (
		<ItemScope items={rows.map(({ item }) => item.reference)}>
			<RecordChecks
				state={state}
				aria-label={LIST_LABEL}
				columns={RESULT_COLUMNS}
				words={CHECK_WORDS}
			>
				{(empty) =>
					byDay ? (
						<RecordDayTable
							aria-label={LIST_LABEL}
							columns={RESULT_COLUMNS}
							rows={rows}
							dateOf={(check) => check.recordedAt}
							rowKey={(check) => check.id}
							renderRow={(check) => <CheckRow check={check} />}
							empty={empty}
							loadingMore={loadingMore}
						/>
					) : (
						<RecordGroupedTable
							aria-label={LIST_LABEL}
							columns={RESULT_COLUMNS}
							groups={byActionability(rows)}
							rowKey={(check) => check.id}
							renderRow={(check) => <CheckRow check={check} withDay />}
							empty={empty}
							loadingMore={loadingMore}
						/>
					)
				}
			</RecordChecks>
		</ItemScope>
	);
}

function actionabilityRank(check: ReviewCheck): string {
	if (check.outcome === "NOT_MET") {
		return check.severity === null
			? OUTCOME_DEFS.NOT_MET.label
			: `${OUTCOME_DEFS.NOT_MET.label} · ${definitionFor(SEVERITY_DEFS, check.severity).label}`;
	}
	if (check.outcome === "MET") {
		return OUTCOME_DEFS.MET.label;
	}
	return `${OUTCOME_DEFS.DOES_NOT_APPLY.label} or ${OUTCOME_DEFS.COULD_NOT_DETERMINE.label.toLowerCase()}`;
}

// Preserve server ranks across pages; a returning rank must join its existing table body.
export function byActionability(
	rows: readonly ReviewCheck[],
): { label: string; rows: ReviewCheck[] }[] {
	const groups: { label: string; rows: ReviewCheck[] }[] = [];
	for (const row of rows) {
		const label = actionabilityRank(row);
		const group = groups.find((candidate) => candidate.label === label);
		if (group) {
			group.rows.push(row);
		} else {
			groups.push({ label, rows: [row] });
		}
	}
	return groups;
}

export interface ResultExceptionsProps {
	check: Pick<
		ReviewCheck,
		"currentness" | "unverifiableReason" | "capturedAt" | "markedIncorrectAt"
	>;
}

export function ResultExceptions({ check }: ResultExceptionsProps) {
	if (check.currentness === "CURRENT" && check.markedIncorrectAt === null) {
		return null;
	}
	return (
		<span className="flex flex-wrap items-center gap-1.5">
			<ClaimCurrentnessBadge freshness={check} />
			{check.markedIncorrectAt !== null && <StatusBadge def={CHECK_MARK_DEFS.INCORRECT} />}
		</span>
	);
}

export interface CheckRowProps {
	check: ReviewCheck;
	withDay?: boolean;
}

// Reserve row severity labels for costly problems; ordinary severities remain in the detail sheet.
function costlySeverity(check: ReviewCheck) {
	return check.outcome === "NOT_MET" &&
		(check.severity === "CRITICAL" || check.severity === "MAJOR")
		? definitionFor(SEVERITY_DEFS, check.severity)
		: undefined;
}

export function CheckRow({ check, withDay = false }: CheckRowProps) {
	const today = new Date(useNow());
	const tracked = useTracked({ kind: "check", id: check.id });
	const severity = costlySeverity(check);
	const summary = checkSummaryText(check);
	return (
		<PracticeTableRow
			link={{
				text: "Open check",
				name: `${summary}, ${formatDayTime(check.recordedAt, today)}`,
				render: <DetailStackLink entry={checkLevel(check.id)} single />,
			}}
			variant={tracked ? "highlighted" : undefined}
			action={
				<RecordRowActions
					record={{ kind: "check", id: check.id }}
					reviewId={check.reviewId}
					name={`check ${summary}`}
				/>
			}
		>
			<RecordTimeCell
				status={checkOutcomeDef(check.outcome, check.problemCount)}
				at={check.recordedAt}
				statusTooltip={false}
				withDay={withDay}
			/>
			<TableCell className="align-top whitespace-normal">
				<span className="flex min-w-0 flex-col items-start gap-1.5">
					<span className="max-w-md text-sm font-semibold break-words">{summary}</span>
					<span className="flex max-w-full flex-wrap items-center gap-x-2 gap-y-1 text-xs text-muted-foreground">
						<ReviewPracticeName practiceName={check.practiceName} group={null} />
						{check.outcome === "NOT_MET" && check.problemCount > 0 && (
							<span>{problemCount(check.problemCount)}</span>
						)}
						{severity && <StatusLabel def={severity} className="text-xs" />}
						<ResultOriginNote origin={check.origin} />
					</span>
					<ResultExceptions check={check} />
				</span>
			</TableCell>
			<ReviewItemCell item={check.item} linked={false} />
		</PracticeTableRow>
	);
}
