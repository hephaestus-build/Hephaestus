import { ClockIcon } from "lucide-react";
import type { SyncSource } from "@/areas/context/connections/lib/settings";

import type { SyncJob } from "@/api/types.gen";
import { Badge } from "@/components/ui/badge";
import { Progress } from "@/components/ui/progress";
import { Spinner } from "@/components/ui/spinner";
import { hasText } from "@/lib/text";

import { formatNumber } from "@/lib/numbers";
import { jobTypeLabel, phaseLabel, waitsToContinue } from "./sync-format";

export interface WorkspaceActiveJobProgressProps {
	entry?: SyncSource;
	job?: SyncJob | null;
}

/** Only job-wide counts can drive the progress bar. The current step describes one phase. */
export function WorkspaceActiveJobProgress({ job, entry }: WorkspaceActiveJobProgressProps) {
	if (!job) {
		return null;
	}

	if (waitsToContinue(job)) {
		return (
			<p className="flex items-center gap-2 text-sm text-muted-foreground">
				<ClockIcon className="size-4 shrink-0" aria-hidden />
				{jobTypeLabel(job.type)} stopped and will continue by itself.
			</p>
		);
	}

	if (job.status === "PENDING") {
		return (
			<p className="flex items-center gap-2 text-sm text-muted-foreground">
				<ClockIcon className="size-4 shrink-0" aria-hidden />
				{jobTypeLabel(job.type)} queued
			</p>
		);
	}
	const processed = job.itemsProcessed;
	const total = job.itemsTotal;
	const { currentStep, phase } = job.progress ?? {};
	const isDeterminate = processed != null && total != null && total > 0;

	// The step is long by design (repo name plus an id range), so it gets its own line under the bar;
	// sharing the bar's row would truncate exactly the part that says what is happening.
	return (
		<div className="space-y-1.5 text-sm text-muted-foreground">
			<div className="flex items-center gap-2">
				{isDeterminate ? (
					<>
						<Progress
							value={Math.min(100, Math.round((processed / total) * 100))}
							className="w-32 shrink-0"
							aria-label="Sync progress"
							getValueLabel={() =>
								`${formatNumber(processed)} of ${formatNumber(total)} records${
									hasText(currentStep) ? `, ${currentStep}` : ""
								}`
							}
						/>
						<span className="shrink-0 tabular-nums">
							{formatNumber(processed)}/{formatNumber(total)}
						</span>
					</>
				) : (
					<>
						<Spinner className="size-4 shrink-0" />
						{!hasText(currentStep) && <span>{jobTypeLabel(job.type)} running…</span>}
					</>
				)}
				{hasText(phase) && (
					<Badge variant="secondary" className="shrink-0">
						{phaseLabel(phase, entry)}
					</Badge>
				)}
			</div>
			{hasText(currentStep) && (
				<p className="truncate" title={currentStep}>
					{currentStep}
				</p>
			)}
		</div>
	);
}
