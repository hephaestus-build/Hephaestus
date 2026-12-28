import { Link } from "@tanstack/react-router";
import { AlertCircleIcon, DownloadIcon, InfoIcon } from "lucide-react";
import type { ReactNode } from "react";

import type {
	ProblemBaselineState,
	ReviewDetail,
	ReviewStatus,
	ScanReport,
	ScanReportItem,
	ScanReportProblem,
} from "@/api/types.gen";
import { reviewLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { showsTimes, withheldContentWords } from "@/areas/reviews/vocabulary/review-content-state";
import { ReviewDayTime } from "@/areas/reviews/vocabulary/ReviewDayTime";
import {
	REMOVAL_GUARD_DEFS,
	SCAN_COMPARISON_DEFS,
} from "@/areas/reviews/vocabulary/scan-baseline-defs";
import {
	type ScanEntryStatus,
	SCAN_EXCLUSION_SENTENCES,
} from "@/areas/reviews/vocabulary/scan-entry-defs";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { LineTabsRail } from "@/components/patterns/details/LineTabsRail";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { REVIEW_ORIGIN_DEFS } from "@/components/practice-vocabulary/review-origin-defs";
import {
	shownReviewStatusDef,
	REVIEW_STATUS_DEFS,
	reviewStopReasonSentence,
} from "@/components/practice-vocabulary/review-status-defs";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { accountName } from "@/lib/account-name";
import { formatDate } from "@/lib/dates";
import { formatCapUsd } from "@/lib/money";
import { problemDetailOf } from "@/lib/problem-detail";
import type { PagedListState, RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import {
	countedNothing,
	knownReasonSentence,
	repositoryName,
	type ReportProgress,
	reportProgress,
	shortVersion,
	withheldSentence,
} from "./report-display";
import { REPORT_TABS, type ReportTab } from "./report-search";
import { ReportCounts } from "./ReportCounts";
import { ReportFileTable } from "./ReportFileTable";
import { ReportPracticeTable } from "./ReportPracticeTable";
import { ReportProblemTable } from "./ReportProblemTable";
import { ReviewReportSkeleton } from "./ReviewReportSkeleton";

export type ReviewReportState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	/** A team's review whose content the reader may not read: its metadata only (ADR 0167 decision 3). */
	| { status: "withheld"; review: ReviewDetail }
	| {
			status: "ready";
			review: ReviewDetail;
			report: ScanReport;
			refreshFailure?: RefreshFailure;
	  };

export interface SarifExport {
	pending: boolean;
	error?: unknown;
	onRun: () => void;
}

export interface ReviewReportPageProps {
	embedded?: boolean;
	workspaceSlug: string;
	reviewId: string;
	state: ReviewReportState;
	tab: ReportTab;
	onTabChange: (tab: ReportTab) => void;
	problems: PagedListState<ScanReportProblem>;
	problemFilter: ProblemBaselineState | undefined;
	onProblemFilterChange: (filter: ProblemBaselineState | undefined) => void;
	files: PagedListState<ScanReportItem>;
	fileFilter: ScanEntryStatus | undefined;
	onFileFilterChange: (filter: ScanEntryStatus | undefined) => void;
	exportSarif: SarifExport;
}

// A partial review may have listed every file and still withheld some, so the note names only the
// scope; the recorded reason after it says why.
const PARTIAL_SENTENCE = "These counts cover only the work it reached.";

const TAB_LABELS: Record<ReportTab, string> = {
	problems: "Problems",
	files: "Files",
	practices: "Practices",
};

export function ReviewReportPage({
	embedded = false,
	state,
	workspaceSlug,
	reviewId,
	exportSarif,
	...tables
}: ReviewReportPageProps) {
	const review = state.status === "ready" || state.status === "withheld" ? state.review : undefined;
	const report = state.status === "ready" ? state.report : undefined;
	const content = (
		<>
			{state.status === "loading" && <ReviewReportSkeleton />}
			{state.status === "error" && (
				<QueryErrorAlert {...state} title="We could not load this report" />
			)}
			{state.status === "withheld" && (
				<p className="text-sm text-muted-foreground">
					{withheldContentWords(state.review.contentState)}
				</p>
			)}
			{state.status === "ready" && (
				<LoadedReport
					workspaceSlug={workspaceSlug}
					state={state}
					exportSarif={exportSarif}
					{...tables}
				/>
			)}
		</>
	);
	if (embedded) {
		return (
			<Section
				id="repository-report"
				title="Repository report"
				description={review !== undefined && <ReportMetadata review={review} report={report} />}
				actions={
					report === undefined ? undefined : (
						<ExportSarif report={report} exportSarif={exportSarif} />
					)
				}
			>
				{content}
			</Section>
		);
	}
	return (
		<PageLayout>
			<PageHeader
				back={
					<PageBackLink
						render={
							<Link
								to="/w/$workspaceSlug/admin/practices/reviews"
								params={{ workspaceSlug }}
								search={detailSearch(reviewLevel(reviewId))}
							/>
						}
					>
						Back to the review
					</PageBackLink>
				}
				title={review === undefined ? "Review report" : repositoryName(review.item)}
				status={
					review !== undefined && (
						<StatusBadge
							def={shownReviewStatusDef(
								REVIEW_STATUS_DEFS,
								review.status,
								null,
								review.feedbackAfterReview,
							)}
						/>
					)
				}
				description={review !== undefined && <ReportMetadata review={review} report={report} />}
				actions={
					report === undefined ? undefined : (
						<ExportSarif report={report} exportSarif={exportSarif} />
					)
				}
			/>
			{content}
		</PageLayout>
	);
}

const EXPORT_REFUSAL_ID = "review-report-export-refusal";
const PUBLIC_ONLY_REASON: Record<
	ScanReport["availability"]["repositoryVisibility"],
	string | undefined
> = {
	PUBLIC: undefined,
	NOT_PUBLIC:
		"SARIF export covers only repositories that are public on GitHub or GitLab. Hephaestus last recorded this repository as not public.",
	UNCONFIRMED:
		"SARIF export covers only repositories that are public on GitHub or GitLab. Hephaestus has not confirmed recently that this repository is public.",
};

function ExportSarif({ report, exportSarif }: { report: ScanReport; exportSarif: SarifExport }) {
	// The server refuses the export too; the reason shows before anyone tries (ADR 0125 decision 7).
	const refusal =
		reportProgress(report.status) === "active"
			? "SARIF export is available when the review has ended."
			: PUBLIC_ONLY_REASON[report.availability.repositoryVisibility];
	return (
		<div className="flex min-w-0 flex-col items-start gap-2 @2xl/page-header:items-end">
			<Button
				pending={exportSarif.pending}
				type="button"
				variant="outline"
				disabled={exportSarif.pending || report.availability.expired || refusal !== undefined}
				aria-describedby={refusal === undefined ? undefined : EXPORT_REFUSAL_ID}
				onClick={exportSarif.onRun}
			>
				<DownloadIcon aria-hidden />
				{exportSarif.pending ? "Exporting SARIF…" : "Export SARIF"}
			</Button>
			{refusal !== undefined && (
				<p
					id={EXPORT_REFUSAL_ID}
					className="max-w-xs text-sm text-muted-foreground @2xl/page-header:text-end"
				>
					{refusal}
				</p>
			)}
		</div>
	);
}

function ReportMetadata({ review, report }: { review: ReviewDetail; report?: ScanReport }) {
	const version = review.reviewedVersion;
	const fallback =
		review.itemVersion !== null && /^[a-f0-9]{7,64}$/iu.test(review.itemVersion)
			? review.itemVersion
			: null;
	const commit = version !== null && "commit" in version ? version.commit : fallback;
	return (
		<span className="flex flex-wrap items-center gap-x-3 gap-y-1">
			{report !== undefined && (
				<span>
					{report.ref}
					{commit !== null && (
						<span className="font-mono" title={commit}>
							{" "}
							· {shortVersion(commit)}
						</span>
					)}
				</span>
			)}
			{showsTimes(review.contentState) ? (
				<span>{formatDate(review.createdAt)}</span>
			) : (
				<ReviewDayTime at={review.createdAt} utcDay />
			)}
			<span>
				Started by{" "}
				{report === undefined || report.requestedBy === null
					? definitionFor(REVIEW_ORIGIN_DEFS, review.origin).label
					: accountName(report.requestedBy)}
			</span>
			{report !== undefined && <span>Budget {formatCapUsd(Number(report.budgetUsd))}</span>}
		</span>
	);
}

function LoadedReport({
	state: { review, report, refreshFailure },
	workspaceSlug,
	tab,
	onTabChange,
	problems,
	problemFilter,
	onProblemFilterChange,
	files,
	fileFilter,
	onFileFilterChange,
	exportSarif,
}: Omit<ReviewReportPageProps, "state" | "reviewId"> & {
	state: Extract<ReviewReportState, { status: "ready" }>;
}) {
	const progress = reportProgress(report.status);
	const active = progress === "active";
	const { counts } = report;
	const nothingCounted = countedNothing(report.status, counts);
	return (
		<>
			<div className="flex flex-col gap-3">
				{exportSarif.error !== undefined && (
					<Alert variant="destructive">
						<AlertCircleIcon />
						<AlertTitle>We could not export the SARIF file</AlertTitle>
						<AlertDescription>
							{problemDetailOf(exportSarif.error, "Try again in a moment.")}
						</AlertDescription>
					</Alert>
				)}
				{refreshFailure !== undefined && (
					<QueryErrorAlert title="The report may be out of date" {...refreshFailure} />
				)}
				<ReportNotes
					report={report}
					stopReason={review.stopReason}
					progress={progress}
					nothingCounted={nothingCounted}
				/>

				<ReportCounts
					counts={counts}
					recorded={!active && report.recordedCounts !== null}
					progress={progress}
					countedNothing={nothingCounted}
				/>
			</div>
			<Tabs
				value={tab}
				onValueChange={(next) => {
					const chosen = REPORT_TABS.find((candidate) => candidate === next);
					if (chosen !== undefined) {
						onTabChange(chosen);
					}
				}}
				className="gap-4"
			>
				<LineTabsRail>
					<TabsList variant="line" aria-label="Report">
						{REPORT_TABS.map((value) => (
							<TabsTrigger key={value} value={value}>
								{TAB_LABELS[value]}
							</TabsTrigger>
						))}
					</TabsList>
				</LineTabsRail>
				<TabsContent value="problems">
					{problems.status === "ready" && problems.refreshFailure !== undefined && (
						<QueryErrorAlert title="Problems may be out of date" {...problems.refreshFailure} />
					)}
					<ReportProblemTable
						workspaceSlug={workspaceSlug}
						state={problems}
						filter={problemFilter}
						onFilterChange={onProblemFilterChange}
						changes={report.problemChanges}
						pairsWithoutResult={counts.withheld + counts.notReviewed}
						progress={progress}
					/>
				</TabsContent>
				<TabsContent value="files">
					{files.status === "ready" && files.refreshFailure !== undefined && (
						<QueryErrorAlert
							title="Files and practices may be out of date"
							{...files.refreshFailure}
						/>
					)}
					<ReportFileTable
						workspaceSlug={workspaceSlug}
						state={files}
						filter={fileFilter}
						onFilterChange={onFileFilterChange}
						progress={progress}
					/>
				</TabsContent>
				<TabsContent value="practices">
					<ReportPracticeTable practices={report.practices} progress={progress} />
				</TabsContent>
			</Tabs>
		</>
	);
}

function Note({ title, children }: { title: string; children: ReactNode }) {
	return (
		<Alert>
			<InfoIcon />
			<AlertTitle>{title}</AlertTitle>
			<AlertDescription>{children}</AlertDescription>
		</Alert>
	);
}

/** Why a review that stopped says nothing about the code it did not reach. Failed is an error, not a note. */
function StoppedNote({
	status,
	stopReason,
	nothingCounted,
}: {
	status: ReviewStatus;
	stopReason: ReviewDetail["stopReason"];
	nothingCounted: boolean;
}) {
	const failed = status === "FAILED";
	const reason = stopReason === null ? "" : ` ${reviewStopReasonSentence(stopReason)}`;
	return (
		<Alert variant={failed ? "destructive" : "warning"}>
			<AlertCircleIcon />
			<AlertTitle>
				{failed ? "Review failed" : shownReviewStatusDef(REVIEW_STATUS_DEFS, status).label}
			</AlertTitle>
			<AlertDescription>
				{nothingCounted
					? `The review stopped before it reviewed any file.${reason} Nothing here says the code is clean. Request a new review to try again.`
					: `${PARTIAL_SENTENCE}${reason}`}
			</AlertDescription>
		</Alert>
	);
}

function progressSentence({ counts }: ScanReport): string {
	const finished = counts.reviewed + counts.withheld + counts.notReviewed;
	return counts.practiceItemPairs === undefined
		? `${finished} practice and file pairs finished so far. The total is known once every file is listed.`
		: `${finished} of ${counts.practiceItemPairs} practice and file pairs finished.`;
}

function ReportNotes({
	report,
	stopReason,
	progress,
	nothingCounted,
}: {
	report: ScanReport;
	stopReason: ReviewDetail["stopReason"];
	progress: ReportProgress;
	nothingCounted: boolean;
}) {
	const comparison = definitionFor(SCAN_COMPARISON_DEFS, report.comparison);
	const guard = definitionFor(REMOVAL_GUARD_DEFS, report.removalGuard.state);
	const stopped = progress === "stopped";
	const failed = report.status === "FAILED";
	const stoppedNote = stopped && (
		<StoppedNote status={report.status} stopReason={stopReason} nothingCounted={nothingCounted} />
	);
	// Both notes speak of an earlier review: what it covered, and its files missing now. With none,
	// neither is true, and the stopped review's own note already says what its counts cover and why.
	const firstReview = report.baselineScanId === null;
	const showComparison =
		report.comparison !== "COMPARABLE" && !(report.comparison === "INCOMPLETE" && firstReview);
	const showGuard =
		report.removalGuard.state !== "NOT_NEEDED" &&
		!(report.removalGuard.state === "INCOMPLETE_LISTING" && firstReview);
	return (
		<>
			{progress === "active" && (
				<Note title={shownReviewStatusDef(REVIEW_STATUS_DEFS, report.status).label}>
					{progressSentence(report)}
				</Note>
			)}
			<AlertRegion>{!failed && stoppedNote}</AlertRegion>
			{failed && stoppedNote}
			<AlertRegion>
				{showComparison && <Note title={comparison.label}>{comparison.description}</Note>}
			</AlertRegion>
			<AlertRegion>
				{showGuard && (
					<Note title={guard.label}>
						{guard.description}
						{report.removalGuard.state === "SUSPECT_LISTING" &&
							` ${report.removalGuard.wouldRemove} of ${report.removalGuard.previousFiles} earlier files were missing.`}
					</Note>
				)}
			</AlertRegion>
			<AlertRegion>
				{report.availability.expired && (
					<Note title="Details no longer kept">
						This review’s file and problem lists and its SARIF export are past their retention. The
						counts stay.
					</Note>
				)}
			</AlertRegion>
			{report.withheldReasons.length > 0 && (
				<ReasonList
					title="Why pairs were withheld"
					reasons={report.withheldReasons.map((reason) => ({
						key: reason.reason,
						sentence: withheldSentence(reason.reason),
						count: reason.count,
					}))}
				/>
			)}
			{report.exclusions !== null && report.exclusions.length > 0 && (
				<ReasonList
					title="Files not eligible for review"
					reasons={Object.entries(SCAN_EXCLUSION_SENTENCES).flatMap(([reason, sentence]) => {
						const count = report.exclusions?.filter((file) => file.reason === reason).length ?? 0;
						return count > 0 ? [{ key: reason, sentence, count }] : [];
					})}
				/>
			)}
			{report.notReviewedReasons.length > 0 && progress !== "active" && (
				<ReasonList
					title="Why pairs were not reviewed"
					reasons={report.notReviewedReasons.map((reason) => ({
						key: reason.reason,
						sentence:
							knownReasonSentence(reason.reason) ??
							"The review ended before these files were reviewed.",
						count: reason.count,
					}))}
				/>
			)}
		</>
	);
}

function ReasonList({
	title,
	reasons,
}: {
	title: string;
	reasons: { key: string; sentence: string; count: number }[];
}) {
	return (
		<section aria-label={title} className="space-y-1 text-sm">
			<h2 className="font-medium">{title}</h2>
			<ul className="space-y-0.5 text-muted-foreground">
				{reasons.map((reason) => (
					<li key={reason.key}>
						<span className="tabular-nums">{reason.count}</span> · {reason.sentence}
					</li>
				))}
			</ul>
		</section>
	);
}
