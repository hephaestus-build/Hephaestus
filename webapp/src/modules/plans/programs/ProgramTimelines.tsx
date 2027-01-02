import { cn } from "cn";
import { MessageSquareIcon, MessageSquareOffIcon, TriangleAlertIcon } from "lucide-react";
import { LoadingRegion } from "@/components/ui/loading-region";

import type { ProgramPreview } from "@/api/types.gen";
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

import type { StepRow, ProgramForm } from "./program-form";
import { INVENTED_PEOPLE, momentText, SILENCE_REASONS } from "./program-words";

type PersonSchedule = ProgramPreview["timelines"][number];
type PreviewMoment = PersonSchedule["moments"][number];

/** `problems`: the server previews no draft that still has problems. */
export type ProgramTimelinesState =
	| { status: "problems" }
	| PanelState<{ timelines: readonly PersonSchedule[] }>;

export interface ProgramTimelinesProps {
	/** The draft as the server holds it, which is the one that the preview shows. */
	saved: ProgramForm;
	state: ProgramTimelinesState;
	/** The form holds changes that the preview does not show. */
	outdated: boolean;
}

/** What the saved draft would do for four invented people. */
export function ProgramTimelines({ saved, state, outdated }: ProgramTimelinesProps) {
	return (
		<div className="space-y-4">
			<p className="max-w-2xl text-sm text-muted-foreground">
				Hephaestus does not write at the moments of a program yet. The preview counts when it would,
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
const STEP_MARK = "h-4 w-0.5 bg-foreground/50";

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
				<span className={STEP_MARK} /> Due date of a step
			</span>
		</div>
	);
}

const times = (count: number) => (count === 1 ? "once" : `${count} times`);

/** How often Hephaestus would write, and why it would stay silent otherwise. */
function outcomeText(moments: readonly PreviewMoment[]): string {
	if (moments.length === 0) {
		return "No moment comes up.";
	}
	const reasons = new Map<string, number>();
	for (const { silence } of moments) {
		if (silence != null) {
			reasons.set(SILENCE_REASONS[silence], (reasons.get(SILENCE_REASONS[silence]) ?? 0) + 1);
		}
	}
	const silent = [...reasons.values()].reduce((sum, count) => sum + count, 0);
	const written = moments.length - silent;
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

function PersonTimeline({ saved, timeline }: { saved: ProgramForm; timeline: PersonSchedule }) {
	const { name, situation } = INVENTED_PEOPLE[timeline.person];
	return (
		<Card size="sm">
			<CardHeader>
				<CardTitle render={<h3>{name}</h3>} />
				<CardDescription>{situation}</CardDescription>
			</CardHeader>
			<CardContent className="space-y-2">
				<Track saved={saved} moments={timeline.moments} />
				<p>{outcomeText(timeline.moments)}</p>
				{timeline.moments.length > 0 && (
					<Collapsible>
						<CollapsibleSummary>Each moment for {name}</CollapsibleSummary>
						<CollapsibleContent>
							<Timeline aria-label={`Moments for ${name}`}>
								{timeline.moments.map((moment) => (
									<MomentItem
										key={`${moment.moment} ${moment.at.getTime()}`}
										saved={saved}
										moment={moment}
									/>
								))}
							</Timeline>
						</CollapsibleContent>
					</Collapsible>
				)}
			</CardContent>
		</Card>
	);
}

function MomentItem({ saved, moment }: { saved: ProgramForm; moment: PreviewMoment }) {
	const { at, silence } = moment;
	const planned = saved.moments.find(({ key }) => key === moment.moment);
	const Icon = silence == null ? MessageSquareIcon : MessageSquareOffIcon;
	return (
		<TimelineItem>
			<TimelineMarker variant="icon">
				<Icon aria-hidden />
			</TimelineMarker>
			<TimelineConnector />
			<TimelineTitle>
				{silence == null
					? "Hephaestus would write."
					: `Hephaestus would stay silent: ${SILENCE_REASONS[silence]}.`}
			</TimelineTitle>
			<TimelineTime dateTime={at.toISOString()}>
				{formatZonedDayTime(at, saved.timeZone)}
			</TimelineTime>
			{planned !== undefined && (
				<TimelineDescription>
					{momentText(planned, saved.steps)}: {planned.help}
				</TimelineDescription>
			)}
		</TimelineItem>
	);
}

const DAY_MS = 24 * 60 * 60 * 1000;
/** Marks closer than this share of the track cover each other, so one of them is enough. */
const MARK_STEPS = 200;

function stepTime(step: StepRow, start: number): number {
	return step.when === "DATE" ? Date.parse(step.dueOn) : start + (step.dueAfterDays ?? 0) * DAY_MS;
}

/** The program from its first to its last day. The sentence under it says the same to a screen reader. */
function Track({ saved, moments }: { saved: ProgramForm; moments: readonly PreviewMoment[] }) {
	const start = Date.parse(saved.startsOn);
	// A step that a person moved can lie after the last day, and its moments with it.
	const end = Math.max(Date.parse(saved.endsOn) + DAY_MS, ...moments.map(({ at }) => at.getTime()));
	const place = (time: number) => {
		const share = Math.min(1, Math.max(0, (time - start) / (end - start)));
		return Math.round(share * MARK_STEPS) / MARK_STEPS;
	};
	const marks = [
		{
			look: STEP_MARK,
			places: saved.steps.map((step) => place(stepTime(step, start))),
		},
		{
			look: SILENT_MARK,
			places: moments.filter(({ silence }) => silence != null).map(({ at }) => place(at.getTime())),
		},
		{
			look: WRITES_MARK,
			places: moments.filter(({ silence }) => silence == null).map(({ at }) => place(at.getTime())),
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
