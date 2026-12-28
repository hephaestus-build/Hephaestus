import type { ReactNode } from "react";

import type { ScanCounts as ScanCountsData } from "@/api/types.gen";
import { SCAN_ENTRY_DEFS } from "@/areas/reviews/vocabulary/scan-entry-defs";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";

import type { ReportProgress } from "./report-display";

export interface ReportCountsProps {
	counts: ScanCountsData;
	recorded: boolean;
	progress: ReportProgress;
	/** The review stopped before it counted any practice and file pair, so it shows no figures. */
	countedNothing: boolean;
	compact?: boolean;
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
	compact = false,
}: ReportCountsProps) {
	// An ended review with no total never listed every file; "yet" would promise a figure that will not come.
	const unknown = progress === "active" ? "Not known yet" : "Not known";
	const figure = (value: number) => (countedNothing ? <NotCounted /> : value);
	if (compact) {
		const countsToShow = [
			{ label: "Files", value: counts.files },
			{ label: "Practice checks", value: counts.practiceItemPairs },
			{ label: OUTCOME_DEFS.MET.label, value: counts.met },
			{ label: OUTCOME_DEFS.NOT_MET.label, value: counts.notMet },
			{ label: OUTCOME_DEFS.DOES_NOT_APPLY.label, value: counts.doesNotApply },
			{ label: OUTCOME_DEFS.COULD_NOT_DETERMINE.label, value: counts.couldNotDetermine },
			{ label: "Problems", value: counts.problems },
			{ label: SCAN_ENTRY_DEFS.REUSED.label, value: counts.reused },
			{ label: SCAN_ENTRY_DEFS.WITHHELD.label, value: counts.withheld },
			{ label: SCAN_ENTRY_DEFS.NOT_REVIEWED.label, value: counts.notReviewed },
		].filter(({ value }) => value !== undefined && value > 0);
		return countsToShow.length === 0 ? null : (
			<dl
				aria-label="Counts"
				className="grid grid-cols-2 gap-4 rounded-lg border p-4 sm:grid-cols-4"
			>
				{countsToShow.map((count) => (
					<Figure key={count.label} {...count} />
				))}
			</dl>
		);
	}
	return (
		<section aria-label="Counts" className="space-y-4 rounded-lg border p-4">
			<dl className="grid grid-cols-2 gap-4 sm:grid-cols-3">
				<Figure label="Files" value={counts.files ?? unknown} />
				<Figure label="Practice and file pairs" value={counts.practiceItemPairs ?? unknown} />
			</dl>
			<dl className="grid grid-cols-2 gap-4 border-t pt-4 sm:grid-cols-4 lg:grid-cols-6">
				<Figure
					label={SCAN_ENTRY_DEFS.JUDGED.label}
					value={figure(counts.reviewed - counts.reused)}
				/>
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
				<Figure label={SCAN_ENTRY_DEFS.REUSED.label} value={figure(counts.reused)} />
				<Figure label={SCAN_ENTRY_DEFS.WITHHELD.label} value={figure(counts.withheld)} />
				<Figure label={SCAN_ENTRY_DEFS.NOT_REVIEWED.label} value={figure(counts.notReviewed)} />
			</dl>
			<p className="text-sm text-muted-foreground">
				{countedNothing
					? "The review stopped before it reviewed any file, so it has no counts."
					: `Each file can be reviewed against more than one practice. Reviewed, reused, withheld and not reviewed count practice and file pairs. Reviewed counts only new results from this review.${recorded ? " As recorded when the review ended." : ""}`}
			</p>
		</section>
	);
}
