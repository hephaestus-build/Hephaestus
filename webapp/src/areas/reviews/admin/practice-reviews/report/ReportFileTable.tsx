import { Link } from "@tanstack/react-router";
import { FileSearchIcon } from "lucide-react";
import { definitionFor } from "@/components/patterns/status/status-def";

import type { ScanReportItem } from "@/api/types.gen";
import { resultLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { PracticeTableRow } from "@/areas/reviews/vocabulary/PracticeTable";
import {
	REMOVED_FILE_DEF,
	SCAN_ENTRY_DEFS,
	type ScanEntryStatus,
} from "@/areas/reviews/vocabulary/scan-entry-defs";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { type FilterOption, FilterToggle } from "@/components/patterns/results/FilterToggle";
import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS, problemCount } from "@/components/practice-vocabulary/outcome-defs";
import {
	TableSkeleton,
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { refText } from "@/integrations/items/sentence";
import { formatDate } from "@/lib/dates";
import { hasText } from "@/lib/text";

import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";
import { notReviewedSentence, type ReportProgress, withheldSentence } from "./report-display";
import { REPORT_FILE_FILTERS } from "./report-search";

type FileFilter = ScanEntryStatus | "ALL";

const FILTER_OPTIONS: readonly FilterOption<FileFilter>[] = [
	{ value: "ALL", label: "All" },
	...REPORT_FILE_FILTERS.map((status) => ({
		value: status,
		label: definitionFor(SCAN_ENTRY_DEFS, status).label,
	})),
];

export interface ReportFileTableProps {
	/** Each row with a result opens it in Practice reviews in this workspace. */
	workspaceSlug: string;
	state: PagedListState<ScanReportItem>;
	filter: ScanEntryStatus | undefined;
	onFilterChange: (filter: ScanEntryStatus | undefined) => void;
	progress: ReportProgress;
}

const SKELETON_COLUMNS = ["w-56", "w-40", "w-20", "w-64", null] as const;

const NO_FILES: Record<ReportProgress, { title: string; description?: string }> = {
	active: { title: "No files listed yet" },
	complete: { title: "This review listed no files" },
	stopped: {
		title: "No files were listed",
		description: "The review stopped before it could list the repository’s files.",
	},
};

// Earlier evidence on a not-reviewed row is not this review's result.
export function ReportFileTable({
	workspaceSlug,
	state,
	filter,
	onFilterChange,
	progress,
}: ReportFileTableProps) {
	return (
		<section aria-label="Files" className="space-y-4">
			<FilterToggle
				label="File status"
				options={FILTER_OPTIONS}
				value={filter ?? "ALL"}
				onChange={(next) => onFilterChange(next === "ALL" ? undefined : next)}
			/>
			<ReportFileResults
				workspaceSlug={workspaceSlug}
				state={state}
				filtered={filter !== undefined}
				progress={progress}
			/>
		</section>
	);
}

function ReportFileResults({
	workspaceSlug,
	state,
	filtered,
	progress,
}: {
	workspaceSlug: string;
	state: PagedListState<ScanReportItem>;
	filtered: boolean;
	progress: ReportProgress;
}) {
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not load the files"
				onRetry={state.onRetry}
				pending={state.pending}
			/>
		);
	}
	if (state.status === "ready" && state.rows.length === 0) {
		if (filtered) {
			return (
				<EmptyState icon={<FileSearchIcon />} headingLevel={2} title="No files match this filter" />
			);
		}
		return <EmptyState icon={<FileSearchIcon />} headingLevel={2} {...NO_FILES[progress]} />;
	}
	return (
		<div className="space-y-4">
			<Table
				bordered
				aria-label="Files and practices"
				aria-busy={state.status === "loading" || state.isLoadingMore || undefined}
			>
				<TableHeader>
					<TableRow>
						<TableHead scope="col">File</TableHead>
						<TableHead scope="col">Practice</TableHead>
						<TableHead scope="col">Status</TableHead>
						<TableHead scope="col">Observation</TableHead>
						<TableHead scope="col" className="w-32">
							<span className="sr-only">Open</span>
						</TableHead>
					</TableRow>
				</TableHeader>
				{state.status === "loading" ? (
					<TableSkeleton columns={SKELETON_COLUMNS} />
				) : (
					<ItemScope items={state.rows.map(({ item }) => item.reference)}>
						<TableBody>
							{state.rows.map((entry) => {
								const path = refText(entry.item.reference, "placed");
								const resultId = resultIdOf(entry);
								return (
									<PracticeTableRow
										key={`${entry.item.id}:${entry.practiceSlug}`}
										link={
											resultId === undefined
												? undefined
												: {
														text: "Open observation",
														name: `${path}, ${entry.practiceName}`,
														render: (
															<Link
																to="/w/$workspaceSlug/admin/practices/reviews/results"
																params={{ workspaceSlug }}
																search={detailSearch(resultLevel(resultId))}
															/>
														),
													}
										}
									>
										<TableCell className="max-w-xs">
											<span className="block text-xs whitespace-normal">
												<ItemReference
													to={entry.item.reference}
													level="placed"
													interactive={false}
												/>
											</span>
											{entry.item.removedAt !== undefined && (
												<StatusBadge def={REMOVED_FILE_DEF} className="mt-1" />
											)}
										</TableCell>
										<TableCell className="max-w-48 text-sm">
											<span className="block truncate">{entry.practiceName}</span>
										</TableCell>
										<TableCell>
											<StatusBadge def={definitionFor(SCAN_ENTRY_DEFS, entry.status)} />
										</TableCell>
										<TableCell className="text-sm">
											<EntryResult entry={entry} />
										</TableCell>
									</PracticeTableRow>
								);
							})}
						</TableBody>
					</ItemScope>
				)}
				{state.status === "ready" && state.isLoadingMore && (
					<TableSkeleton columns={SKELETON_COLUMNS} rows={LOADING_MORE_ROWS} continues />
				)}
			</Table>
			{state.status === "ready" && (
				<LoadMore
					hasMore={state.hasMore}
					isLoadingMore={state.isLoadingMore}
					isRefreshing={state.isRefreshing}
					loadMoreError={state.loadMoreError}
					onLoadMore={state.onLoadMore}
					loadOnPress
					items="more files"
				/>
			)}
		</div>
	);
}

/** This review's own result; earlier evidence on a row that was not reviewed is not one. */
function resultIdOf(entry: ScanReportItem): string | undefined {
	return entry.status === "JUDGED" ? entry.resultId : undefined;
}

function EntryResult({ entry }: { entry: ScanReportItem }) {
	switch (entry.status) {
		case "JUDGED": {
			return (
				<div className="space-y-1">
					<div className="flex flex-wrap items-center gap-2">
						<StatusBadge def={definitionFor(OUTCOME_DEFS, entry.outcome)} />
						{entry.problemCount > 0 && (
							<span className="text-muted-foreground">{problemCount(entry.problemCount)}</span>
						)}
					</div>
					{hasText(entry.summary) && <p className="line-clamp-2">{entry.summary}</p>}
				</div>
			);
		}
		case "WITHHELD": {
			return <p className="text-muted-foreground">{withheldSentence(entry.reason)}</p>;
		}
		case "NOT_REVIEWED": {
			return (
				<div className="space-y-1">
					<p className="text-muted-foreground">{notReviewedSentence(entry.reason)}</p>
					<EarlierEvidence result={entry.lastResult} />
				</div>
			);
		}
		case "LISTED": {
			return (
				<div className="space-y-1">
					<p className="text-muted-foreground">Not reviewed yet.</p>
					<EarlierEvidence result={entry.lastResult} />
				</div>
			);
		}
	}
}

function EarlierEvidence({
	result,
}: {
	result: Extract<ScanReportItem, { status: "LISTED" }>["lastResult"];
}) {
	if (result === null) {
		return null;
	}
	return (
		<p className="flex flex-wrap items-center gap-1.5 text-xs text-muted-foreground">
			<span>Earlier evidence, not from this review: {formatDate(result.recordedAt)}</span>
			<StatusBadge def={definitionFor(OUTCOME_DEFS, result.outcome)} />
		</p>
	);
}
