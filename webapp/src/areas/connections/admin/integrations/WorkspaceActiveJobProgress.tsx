import { ClockIcon } from "lucide-react";

import type { SyncJob } from "@/api/types.gen";
import { Badge } from "@/components/ui/badge";
import { Progress } from "@/components/ui/progress";
import { Spinner } from "@/components/ui/spinner";
import { hasText } from "@/lib/text";

import { formatNumber } from "@/lib/numbers";
import { jobTypeLabel, phaseLabel, waitsToContinue } from "./sync-format";

export interface WorkspaceActiveJobProgressProps {
	job?: SyncJob | null;
}

/**
 * What the running job is doing right now, in two layers matching the server's progress contract:
 * `itemsProcessed`/`itemsTotal` are job-global and drive the bar, while `progress.currentStep` is the
 * phase-local sentence ("Backfilling ls1intum/Artemis: issues #4812 → #3200") and `progress.phase`
 * is the chip. `itemsTotal: null` means "not yet known" (a backfill has no high-water marks before its
 * first batch lands), and that path stays a spinner rather than inventing a denominator.
 *
 * A job that waits to continue shows neither: nothing moves until a server takes it.
 */
export function WorkspaceActiveJobProgress({ job }: WorkspaceActiveJobProgressProps) {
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

	const processed = job.itemsProcessed ?? 0;
	const total = job.itemsTotal;
	const { currentStep, phase } = job.progress ?? {};
	const isDeterminate = total != null && total > 0;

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
						{phaseLabel(phase)}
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
