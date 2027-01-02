import { ScanSearchIcon } from "lucide-react";
import { definitionFor } from "@/components/patterns/status/status-def";
import { ItemScope } from "@/domain/items/ItemReference";

import type { ReviewCheck } from "@/api/types.gen";
import { RecordTimeCell } from "@/areas/reviews/runs/RecordTimeCell";
import { ReviewItemCell } from "@/areas/reviews/runs/ReviewItemCell";
import { CHECK_MARK_DEFS } from "@/areas/reviews/vocabulary/check-mark-defs";
import { ClaimCurrentnessBadge } from "@/areas/reviews/vocabulary/ClaimCurrentness";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { PracticeTableRow } from "@/components/patterns/results/RecordRow";
import {
	RecordDayTable,
	RecordGroupedTable,
	type RecordTableColumn,
	WORK_COLUMN,
	ROW_ACTIONS_COLUMN,
	ROW_OPEN_COLUMN,
} from "@/components/patterns/results/RecordTable";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { TableCell } from "@/components/ui/table";
import { checkSummaryText } from "@/domain/learning/check-summary";
import { StatusLabel } from "@/domain/learning/StatusTooltip";
import { checkOutcomeDef, OUTCOME_DEFS, problemCount } from "@/domain/reviews/outcome-defs";
import { REVIEW_ORIGIN_DEFS } from "@/domain/reviews/review-origin-defs";
import { SEVERITY_DEFS } from "@/domain/reviews/severity-defs";
import { formatDayTime } from "@/lib/dates";
import { useNow } from "@/lib/hooks/use-now";

import {
	RecordListState,
	type RecordListStatus,
	type RecordListWords,
} from "@/components/patterns/results/RecordListState";
import { checkLevel } from "./record-levels";
import { RecordRowActions } from "./RecordRowActions";
import { REVIEW_PAGE_SIZE } from "./review-search";
import { ReviewPracticeName } from "./ReviewPracticeLink";
import { useTracked } from "./use-tracked";

/** See `FeedbackReviewChecksState`: a filtered empty state has to carry the way out of itself. */
export type CheckRowsState =
	| Exclude<RecordListStatus, { status: "ready" }>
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
	WORK_COLUMN,
	ROW_ACTIONS_COLUMN,
	ROW_OPEN_COLUMN,
];

const CHECK_WORDS: RecordListWords = {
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
			<RecordListState
				state={state}
				aria-label={LIST_LABEL}
				columns={RESULT_COLUMNS}
				loadingRows={REVIEW_PAGE_SIZE}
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
			</RecordListState>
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
					rowId={check.id}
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
						{check.origin !== "EVENT" && (
							<span>{definitionFor(REVIEW_ORIGIN_DEFS, check.origin).label}</span>
						)}
					</span>
					<ResultExceptions check={check} />
				</span>
			</TableCell>
			<ReviewItemCell item={check.item} linked={false} />
		</PracticeTableRow>
	);
}
