import { Link } from "@tanstack/react-router";
import { AlertCircleIcon, ArrowLeftIcon, DownloadIcon, InfoIcon, OctagonXIcon } from "lucide-react";
import type { ReactNode } from "react";
import { definitionFor } from "@/components/common/status-def";

import type {
	ScanDetail,
	ScanReport,
	ScanReportItem,
	ScanReportProblem,
} from "@tumaet/hephaestus-sdk/generated/types.gen";
import { ReviewDayTime } from "@/components/admin/practice-reviews/ReviewDayTime";
import {
	PracticeTabsList,
	PracticeTabsRail,
	PracticeTabsTrigger,
} from "@/components/common/practice-tabs";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { StatusBadge } from "@/components/common/StatusBadge";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import { PageLayout } from "@/components/layout/PageLayout";
import {
	showsTimes,
	withheldContentWords,
} from "@/components/practice-vocabulary/review-content-state";
import {
	REVIEW_STATUS_DEFS,
	reviewStopReasonSentence,
} from "@/components/practice-vocabulary/review-status-defs";
import {
	type ProblemBaselineState,
	REMOVAL_GUARD_DEFS,
	SCAN_COMPARISON_DEFS,
} from "@/components/practice-vocabulary/scan-baseline-defs";
import {
	SCAN_EXCLUSION_SENTENCES,
	type ScanEntryStatus,
} from "@/components/practice-vocabulary/scan-entry-defs";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogTitle,
	AlertDialogTrigger,
} from "@/components/ui/alert-dialog";
import { Button } from "@/components/ui/button";
import { Tabs, TabsContent } from "@/components/ui/tabs";
import { formatDate } from "@/lib/dates";
import { problemDetailOf } from "@/lib/problem-detail";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import {
	countedNothing,
	knownReasonSentence,
	repositoryName,
	type ScanProgress,
	scanProgress,
	scanStartedBy,
	shortVersion,
	withheldSentence,
} from "./scan-display";
import type { ScanListState } from "./scan-list-state";
import { ScanCounts } from "./ScanCounts";
import { ScanItemTable } from "./ScanItemTable";
import { ScanPracticeTable } from "./ScanPracticeTable";
import { ScanProblemTable } from "./ScanProblemTable";
import { ScanReportSkeleton } from "./ScanReportSkeleton";
import { SCAN_REPORT_TABS, type ScanReportTab } from "./scans-search";

export type ScanReportState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	/** A team scan that the reader may not read: its metadata only (ADR 0167 decision 3). */
	| { status: "withheld"; scan: ScanDetail }
	| { status: "ready"; scan: ScanDetail; report: ScanReport; refreshFailure?: RefreshFailure };

export interface ScanAction {
	pending: boolean;
	error?: unknown;
	onRun: () => void;
}

export interface ScanReportPageProps {
	workspaceSlug: string;
	state: ScanReportState;
	tab: ScanReportTab;
	onTabChange: (tab: ScanReportTab) => void;
	problems: ScanListState<ScanReportProblem>;
	problemFilter: ProblemBaselineState | undefined;
	onProblemFilterChange: (filter: ProblemBaselineState | undefined) => void;
	files: ScanListState<ScanReportItem>;
	fileFilter: ScanEntryStatus | undefined;
	onFileFilterChange: (filter: ScanEntryStatus | undefined) => void;
	cancel: ScanAction;
	exportSarif: ScanAction;
}

// A partial scan may have listed every file and still withheld some, so the note names only the
// scope; the recorded reason after it says why.
export const PARTIAL_SENTENCE = "These counts cover only the work it reached.";

const TAB_LABELS: Record<ScanReportTab, string> = {
	problems: "Problems",
	files: "Files",
	practices: "Practices",
};

export function ScanReportPage(props: ScanReportPageProps) {
	const { state, workspaceSlug } = props;
	if (state.status === "loading") {
		return <ScanReportSkeleton />;
	}
	if (state.status === "error") {
		return (
			<PageLayout>
				<BackToScans workspaceSlug={workspaceSlug} />
				<QueryErrorAlert
					error={state.error}
					title="We could not load this scan"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			</PageLayout>
		);
	}
	if (state.status === "withheld") {
		return <WithheldScan workspaceSlug={workspaceSlug} scan={state.scan} />;
	}
	return (
		<LoadedReport
			{...props}
			scan={state.scan}
			report={state.report}
			refreshFailure={state.refreshFailure}
		/>
	);
}

function BackToScans({ workspaceSlug }: { workspaceSlug: string }) {
	return (
		<Link
			to="/w/$workspaceSlug/admin/practices/scans"
			params={{ workspaceSlug }}
			className="inline-flex items-center gap-1 text-sm text-muted-foreground hover:text-foreground"
		>
			<ArrowLeftIcon aria-hidden className="size-4" />
			Scans
		</Link>
	);
}

/** Takes focus when a stopped scan takes Cancel scan with it. */
const EXPORT_SARIF_ID = "scan-report-export-sarif";
const EXPORT_PUBLIC_ONLY_ID = "scan-report-export-public-only";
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

function ScanHeading({ scan }: { scan: ScanDetail }) {
	const { ref, itemVersion } = scan;
	return (
		<div className="min-w-0 space-y-1">
			<h1 className="text-2xl font-semibold tracking-tight break-words">
				{repositoryName(scan.repository)}
			</h1>
			<p className="flex flex-wrap items-center gap-x-2 gap-y-1 text-sm text-muted-foreground">
				<StatusBadge def={definitionFor(REVIEW_STATUS_DEFS, scan.status)} />
				{scan.contentState === "SHOWN" &&
					typeof ref === "string" &&
					typeof itemVersion === "string" && (
						<span>
							{ref}
							<span className="font-mono"> · {shortVersion(itemVersion)}</span>
						</span>
					)}
				{showsTimes(scan.contentState) ? (
					<span>{formatDate(scan.startedAt ?? scan.createdAt)}</span>
				) : (
					<ReviewDayTime at={scan.startedAt ?? scan.createdAt} utcDay />
				)}
				<span>Started by {scanStartedBy(scan)}</span>
			</p>
		</div>
	);
}

/** A scan whose content the read does not show tells where it stands and how far it got, and nothing more. */
function WithheldScan({ workspaceSlug, scan }: { workspaceSlug: string; scan: ScanDetail }) {
	return (
		<PageLayout>
			<div className="space-y-2">
				<BackToScans workspaceSlug={workspaceSlug} />
				<header>
					<ScanHeading scan={scan} />
				</header>
			</div>
			<p className="text-sm text-muted-foreground">{progressSentence(scan)}</p>
			<p className="text-sm text-muted-foreground">{withheldContentWords(scan.contentState)}</p>
		</PageLayout>
	);
}

interface LoadedReportProps extends ScanReportPageProps {
	refreshFailure?: RefreshFailure;
	scan: ScanDetail;
	report: ScanReport;
}

function LoadedReport({
	refreshFailure,
	workspaceSlug,
	scan,
	report,
	tab,
	onTabChange,
	problems,
	problemFilter,
	onProblemFilterChange,
	files,
	fileFilter,
	onFileFilterChange,
	cancel,
	exportSarif,
}: LoadedReportProps) {
	const progress = scanProgress(scan.status);
	const active = progress === "active";
	// Once the scan stops, Cancel scan and its open dialog leave, and Export SARIF takes their place.
	const keepFocusOnReport = useFocusOnLeave(EXPORT_SARIF_ID);
	const { counts } = report;
	const nothingCounted = countedNothing({ status: scan.status, counts });
	// The server refuses the export too; the reason shows before anyone tries (ADR 0125 decision 7).
	const exportRefusal = PUBLIC_ONLY_REASON[report.availability.repositoryVisibility];
	return (
		<PageLayout>
			<div className="space-y-2">
				<BackToScans workspaceSlug={workspaceSlug} />
				<header className="flex flex-wrap items-start justify-between gap-4">
					<ScanHeading scan={scan} />
					<div className="flex flex-col items-end gap-2">
						{active ? (
							<AlertDialog>
								<AlertDialogTrigger
									render={
										<Button
											ref={keepFocusOnReport}
											pending={cancel.pending}
											type="button"
											variant="outline"
										>
											<OctagonXIcon aria-hidden />
											{cancel.pending ? "Canceling scan…" : "Cancel scan"}
										</Button>
									}
								/>
								<AlertDialogContent>
									<AlertDialogHeader>
										<AlertDialogTitle>Cancel this scan?</AlertDialogTitle>
										<AlertDialogDescription>
											The scan stops and cannot be resumed. Its report keeps the observations
											already recorded.
										</AlertDialogDescription>
									</AlertDialogHeader>
									<AlertDialogFooter>
										<AlertDialogCancel>Keep scan running</AlertDialogCancel>
										<AlertDialogAction
											ref={keepFocusOnReport}
											variant="destructive"
											pending={cancel.pending}
											onClick={cancel.onRun}
										>
											Cancel scan
										</AlertDialogAction>
									</AlertDialogFooter>
								</AlertDialogContent>
							</AlertDialog>
						) : (
							<Button
								id={EXPORT_SARIF_ID}
								pending={exportSarif.pending}
								type="button"
								variant="outline"
								disabled={
									exportSarif.pending || report.availability.expired || exportRefusal !== undefined
								}
								aria-describedby={exportRefusal === undefined ? undefined : EXPORT_PUBLIC_ONLY_ID}
								onClick={exportSarif.onRun}
							>
								<DownloadIcon aria-hidden />
								{exportSarif.pending ? "Exporting SARIF…" : "Export SARIF"}
							</Button>
						)}
						{!active && exportRefusal !== undefined && (
							<p
								id={EXPORT_PUBLIC_ONLY_ID}
								className="max-w-xs text-right text-sm text-muted-foreground"
							>
								{exportRefusal}
							</p>
						)}
					</div>
				</header>
				{active && cancel.error !== undefined && (
					<ActionError title="We could not cancel the scan" error={cancel.error} />
				)}
				{!active && exportSarif.error !== undefined && (
					<ActionError title="We could not export the SARIF file" error={exportSarif.error} />
				)}
			</div>

			{refreshFailure !== undefined && (
				<QueryErrorAlert title="Scan details may be out of date" {...refreshFailure} />
			)}
			<ReportNotes
				scan={scan}
				report={report}
				progress={progress}
				nothingCounted={nothingCounted}
			/>

			<ScanCounts
				counts={counts}
				recorded={!active && report.recordedCounts !== null}
				progress={progress}
				countedNothing={nothingCounted}
			/>

			<Tabs
				value={tab}
				onValueChange={(next) => {
					const chosen = SCAN_REPORT_TABS.find((candidate) => candidate === next);
					if (chosen !== undefined) {
						onTabChange(chosen);
					}
				}}
				className="gap-4"
			>
				<PracticeTabsRail>
					<PracticeTabsList aria-label="Report">
						{SCAN_REPORT_TABS.map((value) => (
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
					<ScanProblemTable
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
					<ScanItemTable
						workspaceSlug={workspaceSlug}
						state={files}
						filter={fileFilter}
						onFilterChange={onFileFilterChange}
						progress={progress}
					/>
				</TabsContent>
				<TabsContent value="practices">
					<ScanPracticeTable practices={report.practices} progress={progress} />
				</TabsContent>
			</Tabs>
		</PageLayout>
	);
}

function ActionError({ title, error }: { title: string; error: unknown }) {
	return (
		<Alert variant="destructive">
			<AlertCircleIcon />
			<AlertTitle>{title}</AlertTitle>
			<AlertDescription>{problemDetailOf(error, "Try again in a moment.")}</AlertDescription>
		</Alert>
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

/** Why a scan that stopped says nothing about the code it did not reach. Failed is an error, not a note. */
function StoppedNote({ scan, nothingCounted }: { scan: ScanDetail; nothingCounted: boolean }) {
	const failed = scan.status === "FAILED";
	const reason =
		scan.stopReason === undefined ? "" : ` ${reviewStopReasonSentence(scan.stopReason)}`;
	return (
		<Alert variant={failed ? "destructive" : "warning"}>
			<AlertCircleIcon />
			<AlertTitle>
				{failed ? "Scan failed" : definitionFor(REVIEW_STATUS_DEFS, scan.status).label}
			</AlertTitle>
			<AlertDescription>
				{nothingCounted
					? `The scan stopped before it reviewed any file.${reason} Nothing here says the code is clean. Start a new scan to try again.`
					: `${PARTIAL_SENTENCE}${reason}`}
			</AlertDescription>
		</Alert>
	);
}

function progressSentence(scan: ScanDetail): string {
	const { listedPairs, terminalPairs, activeJobs, queuedJobs } = scan.progress;
	const finished =
		listedPairs === null
			? `${terminalPairs} practice and file pairs finished so far. The total is known once every file is listed.`
			: `${terminalPairs} of ${listedPairs} practice and file pairs finished.`;
	return `${finished} ${activeJobs} running, ${queuedJobs} waiting.`;
}

function ReportNotes({
	scan,
	report,
	progress,
	nothingCounted,
}: {
	scan: ScanDetail;
	report: ScanReport;
	progress: ScanProgress;
	nothingCounted: boolean;
}) {
	const comparison = definitionFor(SCAN_COMPARISON_DEFS, report.comparison);
	const guard = definitionFor(REMOVAL_GUARD_DEFS, report.removalGuard.state);
	const stopped = progress === "stopped";
	// Both notes speak of an earlier scan: what it covered, and its files missing now. With none,
	// neither is true, and the stopped scan's own note already says what its counts cover and why.
	const firstScan = report.baselineScanId === null;
	const showComparison =
		report.comparison !== "COMPARABLE" && !(report.comparison === "INCOMPLETE" && firstScan);
	const showGuard =
		report.removalGuard.state !== "NOT_NEEDED" &&
		!(report.removalGuard.state === "INCOMPLETE_LISTING" && firstScan);
	return (
		<div className="flex flex-col gap-3">
			{progress === "active" && (
				<Note title={definitionFor(REVIEW_STATUS_DEFS, scan.status).label}>
					{progressSentence(scan)}
				</Note>
			)}
			<AlertRegion>
				{stopped && scan.status !== "FAILED" && (
					<StoppedNote scan={scan} nothingCounted={nothingCounted} />
				)}
			</AlertRegion>
			{stopped && scan.status === "FAILED" && (
				<StoppedNote scan={scan} nothingCounted={nothingCounted} />
			)}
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
						This scan’s file and problem lists and its SARIF export are past their retention. The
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
							"The scan ended before these files were reviewed.",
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
