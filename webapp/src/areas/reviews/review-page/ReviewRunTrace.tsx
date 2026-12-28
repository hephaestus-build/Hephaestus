import type { ReactNode } from "react";

import { REVIEW_STEP_STATE_DEFS } from "@/areas/reviews/vocabulary/review-step-defs";
import { Section } from "@/components/patterns/page/Section";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { useNow } from "@/hooks/use-now";
import { durationBetween } from "@/lib/dates";

export interface ReviewTraceEntry {
	id: string;
	label: string;
	state: "RUNNING" | "SUCCEEDED" | "FAILED" | "CANCELLED" | "INTERRUPTED" | "STOPPED";
	model?: string;
	inputTokens?: number;
	outputTokens?: number;
	startedAt: Date;
	endedAt: Date | null;
	detail?: ReactNode;
}

export interface ReviewTracePhase {
	id: string;
	label: string;
	description?: string;
	entries: ReviewTraceEntry[];
}

export interface ReviewRunTraceProps {
	phases: ReviewTracePhase[];
	cost?: string;
	elapsed?: string;
}

export function ReviewRunTrace({ phases, cost, elapsed }: ReviewRunTraceProps) {
	const now = useNow();
	const entries = phases.flatMap((phase) => phase.entries);
	const start = Math.min(...entries.map((entry) => entry.startedAt.getTime()));
	const endOf = (entry: ReviewTraceEntry) =>
		entry.endedAt?.getTime() ??
		(entry.state === "RUNNING"
			? Math.max(now, entry.startedAt.getTime())
			: entry.startedAt.getTime());
	const end = Math.max(...entries.map(endOf));
	const span = Math.max(1, end - start);
	return (
		<Section title="Review trace">
			{(cost !== undefined || elapsed !== undefined) && (
				<dl className="flex flex-wrap gap-x-8 gap-y-2 text-sm tabular-nums">
					{elapsed !== undefined && (
						<div>
							<dt className="text-muted-foreground">Elapsed</dt>
							<dd className="font-medium">{elapsed}</dd>
						</div>
					)}
					{cost !== undefined && (
						<div>
							<dt className="text-muted-foreground">Cost</dt>
							<dd className="font-medium">{cost}</dd>
						</div>
					)}
				</dl>
			)}
			{phases.length === 0 && (
				<p className="text-sm text-muted-foreground">No trace was kept for this review.</p>
			)}
			{phases.map((phase) => (
				<section key={phase.id} className="space-y-2">
					<h3 className="text-sm font-medium">{phase.label}</h3>
					{phase.description !== undefined && (
						<p className="text-sm text-muted-foreground">{phase.description}</p>
					)}
					{phase.entries.length === 0 && (
						<p className="text-sm text-muted-foreground">No agents have run in this phase.</p>
					)}
					<ol className="divide-y border-y empty:hidden">
						{phase.entries.map((entry) => (
							<li key={entry.id} className="grid min-w-0 gap-1 px-2 py-2 text-sm">
								<div className="flex min-w-0 flex-wrap items-center justify-between gap-2">
									<span className="font-medium wrap-anywhere">{entry.label}</span>
									<div className="flex items-center gap-2">
										{entry.model !== undefined && (
											<span className="text-muted-foreground">{entry.model}</span>
										)}
										<StatusBadge
											def={definitionFor(
												REVIEW_STEP_STATE_DEFS,
												entry.state === "STOPPED" ? "CANCELLED" : entry.state,
											)}
										/>
										{(entry.endedAt !== null || entry.state === "RUNNING") && (
											<span className="text-muted-foreground tabular-nums">
												{durationBetween(entry.startedAt, new Date(endOf(entry)))}
											</span>
										)}
									</div>
								</div>
								{entry.inputTokens !== undefined && entry.outputTokens !== undefined && (
									<p className="text-xs text-muted-foreground tabular-nums">
										{entry.inputTokens} input tokens · {entry.outputTokens} output tokens
									</p>
								)}
								<div className="relative my-1 h-1 rounded-full bg-muted" aria-hidden>
									<div
										className="absolute inset-s-(--trace-start) inset-e-(--trace-end) h-full min-w-1 rounded-full bg-primary/70"
										style={{
											"--trace-start": `${((entry.startedAt.getTime() - start) / span) * 100}%`,
											"--trace-end": `${((end - endOf(entry)) / span) * 100}%`,
										}}
									/>
								</div>
								{entry.detail !== undefined && (
									<Collapsible>
										<CollapsibleSummary>Inspect {entry.label}</CollapsibleSummary>
										<CollapsibleContent>{entry.detail}</CollapsibleContent>
									</Collapsible>
								)}
							</li>
						))}
					</ol>
				</section>
			))}
		</Section>
	);
}
