import type { ReactNode } from "react";

import type { ScanCounts as ScanCountsData } from "@/api/types.gen";
import { SCAN_ENTRY_DEFS } from "@/areas/reviews/vocabulary/scan-entry-defs";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";

import { InlineLink } from "@/components/ui/inline-link";
import type { ReportProgress } from "./report-display";

export interface ReportCountsProps {
	counts: ScanCountsData;
	recorded: boolean;
	progress: ReportProgress;
	/** The review stopped before it counted any practice and file pair, so it shows no figures. */
	countedNothing: boolean;
	withheldReasonsId?: string;
	notReviewedReasonsId?: string;
}

/** A figure the review never reached. A zero there would read as a clean result. */
export function NotCounted() {
	return (
		<>
			<span aria-hidden>—</span>
			<span className="sr-only">Not counted</span>
		</>
	);
}

function Figure({ label, value, note }: { label: string; value: ReactNode; note?: string }) {
	return (
		<div className="min-w-0 space-y-0.5">
			<dt className="text-xs text-muted-foreground">{label}</dt>
			<dd className="text-lg font-semibold tabular-nums">
				{value}
				{note !== undefined && (
					<>
						{" "}
						<span className="text-xs font-normal text-muted-foreground">{note}</span>
					</>
				)}
			</dd>
		</div>
	);
}

// File counts are distinct files; other counts are practice-file pairs. Unknown totals cannot supply percentages.
export function ReportCounts({
	counts,
	recorded,
	progress,
	countedNothing,
	withheldReasonsId,
	notReviewedReasonsId,
}: ReportCountsProps) {
	// An ended review with no total never listed every file; "yet" would promise a figure that will not come.
	const unknown = progress === "active" ? "Not known yet" : "Not known";
	const figure = (value: number) => (countedNothing ? <NotCounted /> : value);
	function exception(value: number, reasonsId: string | undefined, label: string) {
		if (countedNothing || reasonsId === undefined || value === 0) {
			return figure(value);
		}
		return (
			<InlineLink href={`#${reasonsId}`} aria-label={`${value} ${label}. Show reasons`}>
				{value}
			</InlineLink>
		);
	}
	return (
		<section aria-label="Counts" className="space-y-4 rounded-lg border p-4">
			<dl className="grid grid-cols-2 gap-4 sm:grid-cols-3">
				<Figure label="Files" value={counts.files ?? unknown} />
				<Figure label="Practice and file pairs" value={counts.practiceItemPairs ?? unknown} />
			</dl>
			<dl className="grid grid-cols-2 gap-4 border-t pt-4 sm:grid-cols-4">
				<Figure
					label={SCAN_ENTRY_DEFS.JUDGED.label}
					value={figure(counts.reviewed - counts.reused)}
				/>
				<Figure label={SCAN_ENTRY_DEFS.REUSED.label} value={figure(counts.reused)} />
				<Figure
					label={SCAN_ENTRY_DEFS.WITHHELD.label}
					value={exception(counts.withheld, withheldReasonsId, "withheld")}
				/>
				<Figure
					label={SCAN_ENTRY_DEFS.NOT_REVIEWED.label}
					value={exception(counts.notReviewed, notReviewedReasonsId, "not reviewed")}
				/>
			</dl>
			<dl className="grid grid-cols-2 gap-4 border-t pt-4 sm:grid-cols-3 lg:grid-cols-5">
				<Figure label={OUTCOME_DEFS.MET.label} value={figure(counts.met)} />
				<Figure label={OUTCOME_DEFS.NOT_MET.label} value={figure(counts.notMet)} />
				<Figure label={OUTCOME_DEFS.DOES_NOT_APPLY.label} value={figure(counts.doesNotApply)} />
				<Figure
					label={OUTCOME_DEFS.COULD_NOT_DETERMINE.label}
					value={figure(counts.couldNotDetermine)}
				/>
				<Figure
					label="Problems"
					value={figure(counts.problems)}
					note={counts.openProblems === counts.problems ? undefined : `${counts.openProblems} open`}
				/>
			</dl>
			<p className="text-sm text-muted-foreground">
				{countedNothing
					? "The review stopped before checking any files. No counts are available."
					: `Each file can be reviewed against more than one practice. Reviewed, reused, withheld and not reviewed count practice and file pairs. Reviewed counts only new results from this review.${recorded ? " As recorded when the review ended." : ""}`}
			</p>
		</section>
	);
}
