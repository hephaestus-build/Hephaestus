import type { ProgramDocument } from "@/api/types.gen";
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

import { type StepRow, toProgramForm } from "./program-form";
import { daysText, momentText } from "./program-words";

export interface ProgramVersionDialogProps {
	/** The number of the published version to read; `null` keeps the dialog closed. */
	version: number | null;
	state: PanelState<{ program: ProgramDocument }>;
	onClose: () => void;
}

/** One published version, to read. No admin can edit it. */
export function ProgramVersionDialog({ version, state, onClose }: ProgramVersionDialogProps) {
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
					<DialogDescription>A published version cannot be edited.</DialogDescription>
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
					{state.status === "ready" && <VersionContent program={state.program} />}
				</DialogBody>
				<DialogFooter>
					<DialogClose render={<Button variant="outline" />}>Close</DialogClose>
				</DialogFooter>
			</DialogContent>
		</Dialog>
	);
}

const dayText = (day: string) => formatCalendarDate(new Date(day));

function dueText({ when, dueOn, dueAfterDays }: StepRow): string {
	if (when === "DATE") {
		return `due ${dayText(dueOn)}`;
	}
	return `due ${daysText(dueAfterDays ?? 0)} after the start`;
}

function VersionContent({ program }: { program: ProgramDocument }) {
	const { name, purpose, startsOn, endsOn, timeZone, steps, moments } = toProgramForm(program);
	return (
		<div className="space-y-4 text-sm">
			<div className="space-y-1">
				<h3 className="font-medium break-words">{name}</h3>
				<p className="break-words whitespace-pre-wrap">{purpose}</p>
				<p className="text-muted-foreground">
					{dayText(startsOn)} to {dayText(endsOn)}, {timeZoneLabel(timeZone)}
				</p>
			</div>
			<div className="space-y-1">
				<h3 className="font-medium">Steps</h3>
				<ul className="space-y-1">
					{steps.map((step) => (
						<li key={step.id} className="break-words">
							{step.name} <span className="text-muted-foreground">({dueText(step)})</span>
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
								{momentText(moment, steps)}
								<p className="text-muted-foreground">{moment.help}</p>
							</li>
						))}
					</ul>
				)}
			</div>
		</div>
	);
}
