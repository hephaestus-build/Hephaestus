import { Link } from "@tanstack/react-router";
import { CircleCheckIcon, CircleDashedIcon, HourglassIcon, SearchXIcon } from "lucide-react";
import { definitionFor } from "@/components/patterns/status/status-def";
import { CitationEvidence, CitationLocation } from "@/integrations/citations/CitationEvidence";
import { isAvailableReference, isVisibleReference } from "@/lib/item-reference";
import { hasText } from "@/lib/text";

import type { ProblemChanges, ScanReportProblem } from "@/api/types.gen";
import { citationLocation } from "@/areas/reviews/admin/practice-reviews/ResultEvidence";
import { problemLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { PracticeTableRow } from "@/areas/reviews/vocabulary/PracticeTable";
import {
	baselineDef,
	PROBLEM_BASELINE_STATES,
	type ProblemBaselineState,
	SCAN_BASELINE_DEFS,
} from "@/areas/reviews/vocabulary/scan-baseline-defs";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { type FilterOption, FilterToggle } from "@/components/patterns/results/FilterToggle";
import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { SEVERITY_DEFS } from "@/components/practice-vocabulary/severity-defs";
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

import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";
import type { ReportProgress } from "./report-display";

type BaselineFilter = ProblemBaselineState | "ALL";

export interface ReportProblemTableProps {
	/** Each row opens its problem in Practice reviews in this workspace. */
	workspaceSlug: string;
	state: PagedListState<ScanReportProblem>;
	filter: ProblemBaselineState | undefined;
	onFilterChange: (filter: ProblemBaselineState | undefined) => void;
	changes: ProblemChanges;
	pairsWithoutResult: number;
	/** Only a review through every file can say it recorded no problems. */
	progress: ReportProgress;
}

const SKELETON_COLUMNS = ["w-64", "w-48", "w-32", "w-20", null] as const;

function changeCount(changes: ProblemChanges, state: ProblemBaselineState): number {
	switch (state) {
		case "NEW": {
			return changes.new ?? 0;
		}
		case "UNCHANGED": {
			return changes.unchanged;
		}
		case "UPDATED": {
			return changes.updated;
		}
		case "ABSENT": {
			return changes.absent;
		}
	}
}

function citationText(entry: ScanReportProblem) {
	const citation = entry.problem.citations[0];
	const { reference } = entry.item;
	if (
		!isVisibleReference(reference) ||
		(reference.place !== undefined && !isVisibleReference(reference.place)) ||
		!citation
	) {
		return;
	}
	return citationLocation({ ...citation, path: citation.path ?? reference.path ?? null });
}

function ReportEvidence({ entry }: { entry: ScanReportProblem }) {
	const { reference } = entry.item;
	if (
		!isAvailableReference(reference) ||
		(reference.place !== undefined && !isAvailableReference(reference.place))
	) {
		return null;
	}
	const citations = entry.problem.citations.filter(
		(citation) => citation.piece !== null || hasText(citation.quote),
	);
	if (citations.length === 0) {
		return null;
	}
	return (
		<div className="mt-2 max-w-md cursor-auto" data-row-actions>
			<CitationEvidence citations={citations} reference={reference} />
		</div>
	);
}

// Absence proves a fix only after another review under the same standard and method.
export function ReportProblemTable({
	workspaceSlug,
	state,
	filter,
	onFilterChange,
	changes,
	pairsWithoutResult,
	progress,
}: ReportProblemTableProps) {
	const options: readonly FilterOption<BaselineFilter>[] = [
		{ value: "ALL", label: "All" },
		...PROBLEM_BASELINE_STATES.map((value) => ({
			value,
			label: `${SCAN_BASELINE_DEFS[value].label} (${changeCount(changes, value)})`,
		})),
	];
	return (
		<section aria-label="Problems" className="space-y-4">
			<FilterToggle
				label="Compared with the earlier review"
				options={options}
				value={filter ?? "ALL"}
				onChange={(next) => onFilterChange(next === "ALL" ? undefined : next)}
			/>
			<ReportProblemResults
				workspaceSlug={workspaceSlug}
				state={state}
				filtered={filter !== undefined}
				pairsWithoutResult={pairsWithoutResult}
				progress={progress}
			/>
		</section>
	);
}

function ReportProblemResults({
	workspaceSlug,
	state,
	filtered,
	pairsWithoutResult,
	progress,
}: {
	workspaceSlug: string;
	state: PagedListState<ScanReportProblem>;
	filtered: boolean;
	pairsWithoutResult: number;
	progress: ReportProgress;
}) {
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not load the problems"
				onRetry={state.onRetry}
				pending={state.pending}
			/>
		);
	}
	if (state.status === "ready" && state.rows.length === 0) {
		if (filtered) {
			return (
				<EmptyState icon={<SearchXIcon />} headingLevel={2} title="No problems match this filter" />
			);
		}
		if (progress === "active") {
			return (
				<EmptyState
					icon={<HourglassIcon />}
					headingLevel={2}
					title="No problems recorded yet"
					description="Problems appear here as the review reaches files."
				/>
			);
		}
		// Failed, cancelled and partial reviews share this state. A partial review may have reviewed every
		// file and withheld some results, so it names the scope, not a stop.
		if (progress === "stopped") {
			return (
				<EmptyState
					icon={<CircleDashedIcon />}
					headingLevel={2}
					title="No problems recorded in the work it reached"
					description="Its observations cover only the work it reached, so this does not show that the code is clean."
				/>
			);
		}
		return (
			<EmptyState
				icon={<CircleCheckIcon />}
				headingLevel={2}
				title="This review recorded no problems"
				description={
					pairsWithoutResult > 0
						? `That does not mean every practice is met: ${pairsWithoutResult} practice and file ${pairsWithoutResult === 1 ? "pair has" : "pairs have"} no observation in this review.`
						: undefined
				}
			/>
		);
	}
	return (
		<div className="space-y-4">
			<Table
				bordered
				aria-label="Problems in this review"
				aria-busy={state.status === "loading" || state.isLoadingMore || undefined}
			>
				<TableHeader>
					<TableRow>
						<TableHead scope="col">Problem</TableHead>
						<TableHead scope="col">File</TableHead>
						<TableHead scope="col">Practice</TableHead>
						<TableHead scope="col">Compared</TableHead>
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
								const location = citationText(entry);
								const comparison =
									entry.baselineState === null
										? undefined
										: baselineDef(entry.baselineState, entry.absentReason);
								return (
									<PracticeTableRow
										key={entry.problem.id}
										link={{
											text: "Open problem",
											name: `${entry.problem.summary}, ${location ?? refText(entry.item.reference, "placed")}, ${entry.practiceName}`,
											render: (
												<Link
													to="/w/$workspaceSlug/admin/practices/reviews/problems"
													params={{ workspaceSlug }}
													search={detailSearch(problemLevel(entry.problem.id))}
												/>
											),
										}}
									>
										<TableCell className="max-w-md min-w-64 whitespace-normal">
											<div className="flex flex-wrap items-start gap-2">
												<StatusBadge def={definitionFor(SEVERITY_DEFS, entry.problem.severity)} />
												<span className="min-w-0 flex-1 wrap-anywhere">
													{entry.problem.summary}
												</span>
											</div>
											<ReportEvidence entry={entry} />
										</TableCell>
										<TableCell className="max-w-xs">
											<span className="block truncate font-mono text-xs">
												{location === undefined ? (
													<ItemReference
														to={entry.item.reference}
														level="named"
														interactive={false}
													/>
												) : (
													<CitationLocation reference={entry.item.reference} location={location} />
												)}
											</span>
										</TableCell>
										<TableCell className="max-w-48 text-sm">
											<span className="block truncate">{entry.practiceName}</span>
										</TableCell>
										<TableCell className="max-w-56 min-w-40 text-sm whitespace-normal">
											{comparison === undefined ? (
												<span className="text-muted-foreground">Not compared</span>
											) : (
												<div className="space-y-1">
													<StatusBadge def={comparison} />
													{entry.baselineState === "ABSENT" && (
														<p className="text-xs text-muted-foreground">
															{comparison.description}
														</p>
													)}
												</div>
											)}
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
					items="more problems"
				/>
			)}
		</div>
	);
}
