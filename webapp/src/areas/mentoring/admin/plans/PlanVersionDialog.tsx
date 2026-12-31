import type { MentoringPlanDocument } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import {
	Dialog,
	DialogBody,
	DialogClose,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { formatCalendarDate, timeZoneLabel } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";

import { type MilestoneRow, toPlanForm } from "./plan-form";
import { daysText, momentText } from "./plan-words";

export interface PlanVersionDialogProps {
	/** The number of the published version to read; `null` keeps the dialog closed. */
	version: number | null;
	state: PanelState<{ plan: MentoringPlanDocument }>;
	onClose: () => void;
}

/** One published version, as it was published. Nothing in it can change. */
export function PlanVersionDialog({ version, state, onClose }: PlanVersionDialogProps) {
	return (
		<Dialog
			open={version !== null}
			onOpenChange={(open) => {
				if (!open) {
					onClose();
				}
			}}
		>
			<DialogContent className="sm:max-w-lg">
				<DialogHeader>
					<DialogTitle>Version {version}</DialogTitle>
					<DialogDescription>A published version never changes.</DialogDescription>
				</DialogHeader>
				<DialogBody>
					{state.status === "loading" && (
						<LoadingRegion role="region" label="Loading the version">
							<div className="space-y-3">
								<Skeleton className="h-6 w-1/2" />
								<Skeleton className="h-24 w-full" />
							</div>
						</LoadingRegion>
					)}
					{state.status === "error" && (
						<QueryErrorAlert
							title="We could not load this version"
							error={state.error}
							pending={state.pending}
							onRetry={state.onRetry}
						/>
					)}
					{state.status === "ready" && <VersionContent plan={state.plan} />}
				</DialogBody>
				<DialogFooter>
					<DialogClose render={<Button variant="outline" />}>Close</DialogClose>
				</DialogFooter>
			</DialogContent>
		</Dialog>
	);
}

const dayText = (day: string) => formatCalendarDate(new Date(day));

function milestoneDay({ when, date, daysAfterJoining }: MilestoneRow): string {
	if (when === "DATE") {
		return dayText(date);
	}
	return `${daysText(daysAfterJoining ?? 0)} after joining`;
}

function VersionContent({ plan }: { plan: MentoringPlanDocument }) {
	const { name, goal, startsOn, endsOn, timeZone, milestones, moments } = toPlanForm(plan);
	return (
		<div className="space-y-4 text-sm">
			<div className="space-y-1">
				<h3 className="font-medium break-words">{name}</h3>
				<p className="break-words whitespace-pre-wrap">{goal}</p>
				<p className="text-muted-foreground">
					{dayText(startsOn)} to {dayText(endsOn)}, {timeZoneLabel(timeZone)}
				</p>
			</div>
			<div className="space-y-1">
				<h3 className="font-medium">Milestones</h3>
				<ul className="space-y-1">
					{milestones.map((milestone) => (
						<li key={milestone.id} className="break-words">
							{milestone.name}{" "}
							<span className="text-muted-foreground">({milestoneDay(milestone)})</span>
						</li>
					))}
				</ul>
			</div>
			<div className="space-y-1">
				<h3 className="font-medium">Moments</h3>
				{moments.length === 0 ? (
					<p className="text-muted-foreground">This version has no moments.</p>
				) : (
					<ul className="space-y-2">
						{moments.map((moment) => (
							<li key={moment.id} className="break-words">
								{momentText(moment, milestones)}
								<p className="text-muted-foreground">{moment.help}</p>
							</li>
						))}
					</ul>
				)}
			</div>
		</div>
	);
}
