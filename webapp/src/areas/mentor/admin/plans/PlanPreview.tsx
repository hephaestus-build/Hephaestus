import { cn } from "cn";
import { MessageSquareIcon, MessageSquareOffIcon, TriangleAlertIcon } from "lucide-react";
import { LoadingRegion } from "@/components/ui/loading-region";

import type { MentoringPlanPreview } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Timeline,
	TimelineConnector,
	TimelineDescription,
	TimelineItem,
	TimelineMarker,
	TimelineTime,
	TimelineTitle,
} from "@/components/ui/timeline";
import { formatZonedDayTime } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { andList } from "@/lib/text";

import type { MilestoneRow, PlanForm } from "./plan-form";
import { INVENTED_PEOPLE, momentText, SILENCE_REASONS } from "./plan-words";

type PersonSchedule = MentoringPlanPreview["timelines"][number];
type Step = PersonSchedule["steps"][number];

/** `problems`: the server previews no draft that still has problems. */
export type PlanPreviewState =
	| { status: "problems" }
	| PanelState<{ timelines: readonly PersonSchedule[] }>;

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
				Hephaestus does not write at the moments of a plan yet. The preview counts when it would,
				for four invented people who are not members of this workspace.
			</p>
			{state.status === "problems" && (
				<p className="text-sm">
					There is no preview yet. It appears here after you save a draft without problems.
				</p>
			)}
			{state.status === "loading" && (
				<LoadingRegion role="region" label="Loading the preview">
					<div className="space-y-3">
						<Skeleton className="h-24 w-full" />
						<Skeleton className="h-24 w-full" />
					</div>
				</LoadingRegion>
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
						<Alert variant="warning">
							<TriangleAlertIcon aria-hidden />
							<AlertTitle>
								This preview shows the saved draft, without your unsaved changes.
							</AlertTitle>
							<AlertDescription>Save the draft to update the preview.</AlertDescription>
						</Alert>
					)}
					<Legend />
					<ul className="space-y-3">
						{state.timelines.map((timeline) => (
							<li key={timeline.person}>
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

function PersonTimeline({ saved, timeline }: { saved: PlanForm; timeline: PersonSchedule }) {
	const { name, situation } = INVENTED_PEOPLE[timeline.person];
	return (
		<Card size="sm">
			<CardHeader>
				<CardTitle render={<h3>{name}</h3>} />
				<CardDescription>{situation}</CardDescription>
			</CardHeader>
			<CardContent className="space-y-2">
				<Track saved={saved} steps={timeline.steps} />
				<p>{outcomeText(timeline.steps)}</p>
				{timeline.steps.length > 0 && (
					<Collapsible>
						<CollapsibleSummary>Each moment for {name}</CollapsibleSummary>
						<CollapsibleContent>
							<Timeline aria-label={`Moments for ${name}`}>
								{timeline.steps.map((step) => (
									<StepRow key={`${step.moment} ${step.at.getTime()}`} saved={saved} step={step} />
								))}
							</Timeline>
						</CollapsibleContent>
					</Collapsible>
				)}
			</CardContent>
		</Card>
	);
}

function StepRow({ saved, step }: { saved: PlanForm; step: Step }) {
	const moment = saved.moments.find(({ key }) => key === step.moment);
	const Icon = step.silence == null ? MessageSquareIcon : MessageSquareOffIcon;
	return (
		<TimelineItem>
			<TimelineMarker variant="icon">
				<Icon aria-hidden />
			</TimelineMarker>
			<TimelineConnector />
			<TimelineTitle>
				{step.silence == null
					? "Hephaestus would write."
					: `Hephaestus would stay silent: ${SILENCE_REASONS[step.silence]}.`}
			</TimelineTitle>
			<TimelineTime dateTime={step.at.toISOString()}>
				{formatZonedDayTime(step.at, saved.timeZone)}
			</TimelineTime>
			{moment !== undefined && (
				<TimelineDescription>
					{momentText(moment, saved.milestones)}: {moment.help}
				</TimelineDescription>
			)}
		</TimelineItem>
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
