import { Link } from "@tanstack/react-router";
import { AlertCircleIcon, ArrowLeftIcon, DownloadIcon, InfoIcon } from "lucide-react";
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
import { ReviewDayTime } from "@/areas/reviews/admin/practice-reviews/ReviewDayTime";
import { showsTimes, withheldContentWords } from "@/areas/reviews/vocabulary/review-content-state";
import {
	REMOVAL_GUARD_DEFS,
	SCAN_COMPARISON_DEFS,
} from "@/areas/reviews/vocabulary/scan-baseline-defs";
import {
	type ScanEntryStatus,
	SCAN_EXCLUSION_SENTENCES,
} from "@/areas/reviews/vocabulary/scan-entry-defs";
import {
	PracticeTabsList,
	PracticeTabsRail,
	PracticeTabsTrigger,
} from "@/components/common/practice-tabs";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { definitionFor } from "@/components/common/status-def";
import { StatusBadge } from "@/components/common/StatusBadge";
import { detailSearch } from "@/components/layout/detail-drawer/detail-stack";
import { PageLayout } from "@/components/layout/PageLayout";
import { REVIEW_ORIGIN_DEFS } from "@/components/practice-vocabulary/review-origin-defs";
import {
	shownReviewStatusDef,
	REVIEW_STATUS_DEFS,
	reviewStopReasonSentence,
} from "@/components/practice-vocabulary/review-status-defs";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Tabs, TabsContent } from "@/components/ui/tabs";
import { accountName } from "@/lib/account-name";
import { formatDate } from "@/lib/dates";
import { formatCapUsd } from "@/lib/money";
import { problemDetailOf } from "@/lib/problem-detail";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import {
	countedNothing,
	knownReasonSentence,
	repositoryName,
	type ReportProgress,
	reportProgress,
	shortVersion,
	withheldSentence,
} from "./report-display";
import type { ReportListState } from "./report-list-state";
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
	workspaceSlug: string;
	reviewId: string;
	state: ReviewReportState;
	tab: ReportTab;
	onTabChange: (tab: ReportTab) => void;
	problems: ReportListState<ScanReportProblem>;
	problemFilter: ProblemBaselineState | undefined;
	onProblemFilterChange: (filter: ProblemBaselineState | undefined) => void;
	files: ReportListState<ScanReportItem>;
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

export function ReviewReportPage(props: ReviewReportPageProps) {
	const { state, workspaceSlug, reviewId } = props;
	if (state.status === "loading") {
		return <ReviewReportSkeleton />;
	}
	const back = <BackToReview workspaceSlug={workspaceSlug} reviewId={reviewId} />;
	if (state.status === "error") {
		return (
			<PageLayout>
				{back}
				<QueryErrorAlert
					error={state.error}
					title="We could not load this report"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			</PageLayout>
		);
	}
	if (state.status === "withheld") {
		return (
			<PageLayout>
				<div className="space-y-2">
					{back}
					<ReportHeading review={state.review} />
				</div>
				<p className="text-sm text-muted-foreground">
					{withheldContentWords(state.review.contentState)}
				</p>
			</PageLayout>
		);
	}
	return (
		<LoadedReport
			{...props}
			review={state.review}
			report={state.report}
			refreshFailure={state.refreshFailure}
		/>
	);
}

/** The review's own sheet has its history and Cancel; the report only reads. */
function BackToReview({ workspaceSlug, reviewId }: { workspaceSlug: string; reviewId: string }) {
	return (
		<Link
			to="/w/$workspaceSlug/admin/practices/reviews"
			params={{ workspaceSlug }}
			search={detailSearch(reviewLevel(reviewId))}
			className="inline-flex items-center gap-1 text-sm text-muted-foreground hover:text-foreground"
		>
			<ArrowLeftIcon aria-hidden className="size-4" />
			Back to the review
		</Link>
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

function exportRefusal(report: ScanReport, active: boolean): string | undefined {
	return active
		? "SARIF export is available when the review has ended."
		: PUBLIC_ONLY_REASON[report.availability.repositoryVisibility];
}

function ReportHeading({ review, report }: { review: ReviewDetail; report?: ScanReport }) {
	const { itemVersion } = review;
	return (
		<header className="min-w-0 space-y-1">
			<h1 className="text-2xl font-semibold tracking-tight break-words">
				{repositoryName(review.item)}
			</h1>
			<p className="flex flex-wrap items-center gap-x-2 gap-y-1 text-sm text-muted-foreground">
				<StatusBadge
					def={shownReviewStatusDef(
						REVIEW_STATUS_DEFS,
						review.status,
						null,
						review.feedbackAfterReview,
					)}
				/>
				{report !== undefined && itemVersion !== null && (
					<span>
						{report.ref}
						<span className="font-mono"> · {shortVersion(itemVersion)}</span>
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
			</p>
		</header>
	);
}

interface LoadedReportProps extends ReviewReportPageProps {
	refreshFailure?: RefreshFailure;
	review: ReviewDetail;
	report: ScanReport;
}

function LoadedReport({
	refreshFailure,
	workspaceSlug,
	reviewId,
	review,
	report,
	tab,
	onTabChange,
	problems,
	problemFilter,
	onProblemFilterChange,
	files,
	fileFilter,
	onFileFilterChange,
	exportSarif,
}: LoadedReportProps) {
	const progress = reportProgress(report.status);
	const active = progress === "active";
	const { counts } = report;
	const nothingCounted = countedNothing(report.status, counts);
	// The server refuses the export too; the reason shows before anyone tries (ADR 0125 decision 7).
	const refusal = exportRefusal(report, active);
	return (
		<PageLayout>
			<div className="space-y-2">
				<BackToReview workspaceSlug={workspaceSlug} reviewId={reviewId} />
				<div className="flex flex-wrap items-start justify-between gap-4">
					<ReportHeading review={review} report={report} />
					<div className="flex flex-col items-end gap-2">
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
								className="max-w-xs text-right text-sm text-muted-foreground"
							>
								{refusal}
							</p>
						)}
					</div>
				</div>
				{exportSarif.error !== undefined && (
					<Alert variant="destructive">
						<AlertCircleIcon />
						<AlertTitle>We could not export the SARIF file</AlertTitle>
						<AlertDescription>
							{problemDetailOf(exportSarif.error, "Try again in a moment.")}
						</AlertDescription>
					</Alert>
				)}
			</div>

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
				<PracticeTabsRail>
					<PracticeTabsList aria-label="Report">
						{REPORT_TABS.map((value) => (
							<PracticeTabsTrigger key={value} value={value}>
								{TAB_LABELS[value]}
							</PracticeTabsTrigger>
						))}
					</PracticeTabsList>
				</PracticeTabsRail>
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
		</PageLayout>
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
		<div className="flex flex-col gap-3">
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
		</div>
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
