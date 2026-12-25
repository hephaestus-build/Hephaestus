import { cn } from "cn";
import { ChevronRightIcon } from "lucide-react";
import { useState } from "react";

import type { MentoringPlanPreview } from "@/api/types.gen";
import type { PanelState } from "@/components/common/panel-state";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import { Skeleton } from "@/components/ui/skeleton";
import { formatZonedDayTime } from "@/lib/dates";
import { andList } from "@/lib/text";

import type { MilestoneRow, PlanForm } from "./plan-form";
import { INVENTED_PEOPLE, momentText, SILENCE_REASONS } from "./plan-words";

type Timeline = MentoringPlanPreview["timelines"][number];
type Step = Timeline["steps"][number];

/** `problems`: the server previews no draft that still has problems. */
export type PlanPreviewState =
	| { status: "problems" }
	| PanelState<{ timelines: readonly Timeline[] }>;

export interface PlanPreviewProps {
	/** The draft as the server holds it, which is the one that the preview shows. */
	saved: PlanForm;
	state: PlanPreviewState;
	/** The form holds changes that the preview does not show. */
	outdated: boolean;
}

/** What the saved draft would do for four invented people. */
export function PlanPreview({ saved, state, outdated }: PlanPreviewProps) {
	return (
		<div className="space-y-4">
			<p className="max-w-2xl text-sm text-muted-foreground">
				These four people are invented. They are not members of this workspace, and nobody gets a
				message. The preview counts moments only.
			</p>
			{state.status === "problems" && (
				<p className="text-sm">
					There is no preview yet. It appears here after you save a draft without problems.
				</p>
			)}
			{state.status === "loading" && (
				<div role="region" aria-label="Loading the preview" aria-busy="true" className="space-y-3">
					<Skeleton className="h-24 w-full" />
					<Skeleton className="h-24 w-full" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load the preview"
					retrySubject="preview"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<>
					{outdated && (
						<p className="text-sm text-warning">
							This preview shows the saved draft, without your unsaved changes. Save the draft to
							update it.
						</p>
					)}
					<Legend />
					<ul className="space-y-3">
						{state.timelines.map((timeline) => (
							<li key={timeline.person} className="space-y-3 rounded-lg border p-4">
								<PersonTimeline saved={saved} timeline={timeline} />
							</li>
						))}
					</ul>
				</>
			)}
		</div>
	);
}

const WRITES_MARK = "size-2.5 rounded-full border-2 border-primary bg-primary";
const SILENT_MARK = "size-2.5 rounded-full border-2 border-muted-foreground bg-background";
const MILESTONE_MARK = "h-4 w-0.5 bg-foreground/50";

function Legend() {
	return (
		<div aria-hidden className="flex flex-wrap gap-x-4 gap-y-1 text-xs text-muted-foreground">
			<span className="inline-flex items-center gap-1.5">
				<span className={WRITES_MARK} /> Would write
			</span>
			<span className="inline-flex items-center gap-1.5">
				<span className={SILENT_MARK} /> Would stay silent
			</span>
			<span className="inline-flex items-center gap-1.5">
				<span className={MILESTONE_MARK} /> Planned milestone
			</span>
		</div>
	);
}

const times = (count: number) => (count === 1 ? "once" : `${count} times`);

/** How often Hephaestus would write, and why it would stay silent otherwise. */
function outcomeText(steps: readonly Step[]): string {
	if (steps.length === 0) {
		return "No moment comes up.";
	}
	const reasons = new Map<string, number>();
	for (const { silence } of steps) {
		if (silence != null) {
			reasons.set(SILENCE_REASONS[silence], (reasons.get(SILENCE_REASONS[silence]) ?? 0) + 1);
		}
	}
	const silent = [...reasons.values()].reduce((sum, count) => sum + count, 0);
	const written = steps.length - silent;
	const writes =
		written === 0 ? "Hephaestus would not write." : `Hephaestus would write ${times(written)}.`;
	if (silent === 0) {
		return writes;
	}
	const why =
		reasons.size === 1
			? [...reasons.keys()].join("")
			: andList.format([...reasons].map(([reason, count]) => `${reason} (${count})`));
	return `${writes} It would stay silent ${times(silent)}: ${why}.`;
}

function PersonTimeline({ saved, timeline }: { saved: PlanForm; timeline: Timeline }) {
	const [open, setOpen] = useState(false);
	const { name, situation } = INVENTED_PEOPLE[timeline.person];
	return (
		<>
			<div className="space-y-1">
				<h3 className="text-sm font-medium">{name}</h3>
				<p className="text-sm text-muted-foreground">{situation}</p>
			</div>
			<Track saved={saved} steps={timeline.steps} />
			<p className="text-sm">{outcomeText(timeline.steps)}</p>
			{timeline.steps.length > 0 && (
				<Collapsible open={open} onOpenChange={setOpen}>
					<CollapsibleTrigger render={<Button type="button" variant="ghost" size="sm" />}>
						<ChevronRightIcon
							aria-hidden
							className={cn("transition-transform", open && "rotate-90")}
						/>
						Each moment for {name}
					</CollapsibleTrigger>
					<CollapsibleContent>
						<ol className="mt-2 space-y-2 border-l pl-4 text-sm">
							{timeline.steps.map((step) => (
								<StepRow key={`${step.moment} ${step.at.getTime()}`} saved={saved} step={step} />
							))}
						</ol>
					</CollapsibleContent>
				</Collapsible>
			)}
		</>
	);
}

function StepRow({ saved, step }: { saved: PlanForm; step: Step }) {
	const moment = saved.moments.find(({ key }) => key === step.moment);
	return (
		<li>
			<p className="font-medium">{formatZonedDayTime(step.at, saved.timeZone)}</p>
			{moment !== undefined && (
				<p className="text-muted-foreground">
					{momentText(moment, saved.milestones)}: {moment.help}
				</p>
			)}
			<p>
				{step.silence == null
					? "Hephaestus would write."
					: `Hephaestus would stay silent: ${SILENCE_REASONS[step.silence]}.`}
			</p>
		</li>
	);
}

const DAY_MS = 24 * 60 * 60 * 1000;
/** Marks closer than this share of the track cover each other, so one of them is enough. */
const MARK_STEPS = 200;

function milestoneTime(milestone: MilestoneRow, start: number): number {
	return milestone.when === "DATE"
		? Date.parse(milestone.date)
		: start + (milestone.daysAfterJoining ?? 0) * DAY_MS;
}

/** The plan from its first to its last day. The sentence under it says the same to a screen reader. */
function Track({ saved, steps }: { saved: PlanForm; steps: readonly Step[] }) {
	const start = Date.parse(saved.startsOn);
	// A milestone that a person moved can lie after the last day, and its moments with it.
	const end = Math.max(
		Date.parse(saved.endsOn) + DAY_MS,
		...steps.map((step) => step.at.getTime()),
	);
	const place = (time: number) => {
		const share = Math.min(1, Math.max(0, (time - start) / (end - start)));
		return Math.round(share * MARK_STEPS) / MARK_STEPS;
	};
	const marks = [
		{
			look: MILESTONE_MARK,
			places: saved.milestones.map((milestone) => place(milestoneTime(milestone, start))),
		},
		{
			look: SILENT_MARK,
			places: steps.filter((step) => step.silence != null).map((step) => place(step.at.getTime())),
		},
		{
			look: WRITES_MARK,
			places: steps.filter((step) => step.silence == null).map((step) => place(step.at.getTime())),
		},
	];
	return (
		<div aria-hidden className="relative mx-1.5 h-5">
			<span className="absolute inset-x-0 top-1/2 h-px bg-border" />
			{marks.flatMap(({ look, places }) =>
				[...new Set(places)].map((share) => (
					<span
						key={`${look} ${share}`}
						className={cn(
							"absolute top-1/2 left-(--place) -translate-x-1/2 -translate-y-1/2",
							look,
						)}
						style={{ "--place": `${share * 100}%` }}
					/>
				)),
			)}
		</div>
	);
}
