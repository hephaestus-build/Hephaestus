import type { ReactElement, ReactNode } from "react";

import { cn } from "cn";
import { InlineLink } from "@/components/ui/inline-link";
import { formatNumber } from "@/lib/numbers";

import { shortDuration } from "./age-scale";

export interface FlowStage {
	key: string;
	/** The stage in the tool's own words: "Opened", "First review", "Merged". */
	label: string;
	icon?: ReactNode;
	/** How many reached this stage in the period, and in the period before. */
	reached?: { count: number; before?: number };
}

export interface FlowStep {
	key: string;
	/** The step that leads to the next stage, as the figure is read: "to first review". */
	label: string;
	/** How many took this step in the period. */
	count: number;
	/**
	 * The typical time in milliseconds, with the middle half around it, and the typical time of the
	 * period before. Left out below {@link MIN_FOR_MEDIAN}.
	 */
	typical?: { q1: number; median: number; q3: number; before?: number };
	/** A second fact about the step that must not be mixed into its time: "Automation answers after 1 min". */
	note?: string;
	/** How many stand in this step now: they reached the stage before it and not yet the next. */
	waiting?: number;
}

export interface FlowStagesProps {
	/** The stages in order. */
	stages: readonly FlowStage[];
	/** The step after each stage but the last, so one fewer than the stages. */
	steps: readonly FlowStep[];
	/** What moves through the stages: `{ one: "pull request", many: "pull requests" }`. */
	noun: { one: string; many: string };
	/** What the picture shows, for a reader who cannot see it. */
	label: string;
	/** The period before, as a comparison ends: "the week before". */
	previous?: string;
	/** Where the count of a stage leads: the items that reached it in the period. */
	stageLink?: (stage: FlowStage) => ReactElement | undefined;
	/** Where the count of waiting items leads: the items standing in that step now. */
	waitingLink?: (step: FlowStep) => ReactElement | undefined;
	/** Where the time of a step leads: the items of the period, longest first. */
	stepLink?: (step: FlowStep) => ReactElement | undefined;
	className?: string;
}

/** Fewer items than this have no typical time: one slow item would be the whole figure. */
export const MIN_FOR_MEDIAN = 5;

/**
 * How work moves through its stages, and where it is stuck. A stage says how many reached it in
 * the period, beside the count of the period before. Under it, the step to the next stage is a
 * bar on one scale for all steps, from zero, so the slow step is the long bar, and it says how
 * many stand in that step now. On a narrow surface the stages stand under each other.
 *
 * A step shows the median and the middle half, never a mean: one item that stayed open for a
 * year moves a mean and leaves a median where it was.
 */
export function FlowStages({
	stages,
	steps,
	noun,
	label,
	previous,
	stageLink,
	stepLink,
	waitingLink,
	className,
}: FlowStagesProps) {
	const medians = steps.map((step) => step.typical?.median);
	const known = medians.filter((median): median is number => median !== undefined);
	const longest = Math.max(1, ...known);
	const columns = `repeat(${steps.length}, minmax(0, 1fr)) max-content`;
	return (
		<div className={cn("@container", className)}>
			<ol
				aria-label={label}
				className="flex flex-col gap-y-1 @2xl:grid @2xl:grid-cols-(--columns) @2xl:gap-x-6"
				style={{ "--columns": columns }}
			>
				{stages.map((stage, index) => {
					const step = steps[index];
					return (
						<li key={stage.key} className="min-w-0">
							<div className="flex items-center gap-1.5 text-sm">
								{stage.icon}
								<span className="font-medium text-foreground">{stage.label}</span>
								{stage.reached !== undefined && (
									<>
										<span className="font-semibold text-foreground tabular-nums">
											<InlineLink
												tone="inherit"
												render={stage.reached.count > 0 ? stageLink?.(stage) : undefined}
											>
												{formatNumber(stage.reached.count)}
											</InlineLink>
										</span>
										{stage.reached.before !== undefined && previous !== undefined && (
											<span className="text-xs text-muted-foreground tabular-nums">
												{formatNumber(stage.reached.before)} before
												<span className="sr-only">, in {previous}</span>
											</span>
										)}
									</>
								)}
							</div>
							{step !== undefined && (
								<div className="ms-1.5 border-s border-border py-2 ps-4 @2xl:ms-0 @2xl:border-s-0 @2xl:py-0 @2xl:ps-0 @2xl:pt-2">
									<div aria-hidden className="h-2 rounded-full bg-muted">
										<div
											className={cn(
												"h-2 w-(--share) min-w-2 rounded-full",
												step.typical === undefined ? "bg-transparent" : "bg-chart-3",
											)}
											// The bar is as long as its step's share of the longest step.
											style={{
												"--share": `${Math.round(((step.typical?.median ?? 0) / longest) * 100)}%`,
											}}
										/>
									</div>
									<p className="mt-1.5 text-xs text-muted-foreground">
										{step.typical === undefined ? (
											<InlineLink
												tone="muted"
												render={step.count > 0 ? stepLink?.(step) : undefined}
											>
												<span className="text-sm font-semibold text-foreground tabular-nums">
													{formatNumber(step.count)}
												</span>{" "}
												{step.count === 1 ? noun.one : noun.many} {step.label}
											</InlineLink>
										) : (
											<>
												<InlineLink tone="muted" render={stepLink?.(step)}>
													<span className="text-sm font-semibold text-foreground tabular-nums">
														{shortDuration(step.typical.median)}
													</span>{" "}
													{step.label}
												</InlineLink>
												<span className="block">
													Half between {shortDuration(step.typical.q1)} and{" "}
													{shortDuration(step.typical.q3)} · {formatNumber(step.count)}{" "}
													{step.count === 1 ? noun.one : noun.many}
												</span>
												{step.typical.before !== undefined && previous !== undefined && (
													<span className="block">
														{shortDuration(step.typical.before)} in {previous}
													</span>
												)}
											</>
										)}
										{step.typical === undefined && step.count > 0 && (
											<span className="block">Too few for a typical time</span>
										)}
										{step.note !== undefined && <span className="block">{step.note}</span>}
										{step.waiting !== undefined && step.waiting > 0 && (
											<span className="mt-1 block">
												<InlineLink tone="count" render={waitingLink?.(step)}>
													<span className="font-semibold text-foreground tabular-nums">
														{formatNumber(step.waiting)}
													</span>{" "}
													here now
												</InlineLink>
											</span>
										)}
									</p>
								</div>
							)}
						</li>
					);
				})}
			</ol>
		</div>
	);
}
