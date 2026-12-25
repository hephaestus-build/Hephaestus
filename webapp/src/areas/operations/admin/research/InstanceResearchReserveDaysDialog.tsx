import { addDays } from "date-fns";
import { type SubmitEvent, useState } from "react";

import { isoDay } from "@/areas/operations/lib/research-release";
import { Button } from "@/components/ui/button";
import {
	Dialog,
	DialogBody,
	DialogClose,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogForm,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import { Field, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";

import {
	completeRange,
	isReversed,
	NO_DAYS,
	type ResearchDayRange,
	ResearchDayFields,
	startsBefore1970,
	type TypedResearchDays,
} from "./ResearchDayFields";

export interface ResearchDaysToReserve extends ResearchDayRange {
	workspaceId: string;
}

export interface InstanceResearchReserveDaysDialogProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	workspaces: { id: string; label: string }[];
	onReserve: (days: ResearchDaysToReserve) => void;
}

/** Reserves the days of an export that has no record here, so that no new export repeats them. */
export function InstanceResearchReserveDaysDialog({
	open,
	onOpenChange,
	...form
}: InstanceResearchReserveDaysDialogProps) {
	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			{open && <ReserveForm {...form} onDone={() => onOpenChange(false)} />}
		</Dialog>
	);
}

/** Why the server would refuse these days, or nothing while they are complete and allowed or still being typed. */
function daysError(days: TypedResearchDays, tomorrow: string): string | undefined {
	if (isReversed(days)) {
		return "The last day cannot come before the first day.";
	}
	if (days.lastDay > tomorrow || startsBefore1970(days)) {
		return "Choose days from 1970 through tomorrow (UTC).";
	}
	return undefined;
}

function ReserveForm({
	workspaces,
	onReserve,
	onDone,
}: Pick<InstanceResearchReserveDaysDialogProps, "workspaces" | "onReserve"> & {
	onDone: () => void;
}) {
	const [workspaceId, setWorkspaceId] = useState<string | null>(null);
	const [days, setDays] = useState(NO_DAYS);
	const [submitted, setSubmitted] = useState(false);
	const [tomorrow] = useState(() => isoDay(addDays(new Date(), 1)));
	const error = daysError(days, tomorrow);
	const missingWorkspace = submitted && workspaceId === null;

	function submit(event: SubmitEvent<HTMLFormElement>) {
		event.preventDefault();
		setSubmitted(true);
		const range = completeRange(days);
		if (workspaceId === null || error !== undefined || range === undefined) {
			return;
		}
		onReserve({ workspaceId, ...range });
		onDone();
	}

	return (
		<DialogContent>
			<DialogForm onSubmit={submit}>
				<DialogHeader>
					<DialogTitle>Reserve days</DialogTitle>
					<DialogDescription>
						Use this when an export has no record here, for example after a restore. No new export
						of the workspace can include these days. You can change them later.
					</DialogDescription>
				</DialogHeader>
				<DialogBody className="py-1">
					<FieldGroup>
						<Field invalid={missingWorkspace}>
							<FieldLabel>Workspace</FieldLabel>
							<Select
								items={workspaces.map(({ id, label }) => ({ value: id, label }))}
								value={workspaceId}
								onValueChange={setWorkspaceId}
							>
								<SelectTrigger className="w-full">
									<SelectValue placeholder="Select a workspace" />
								</SelectTrigger>
								<SelectContent aria-label="Workspace">
									{workspaces.map(({ id, label }) => (
										<SelectItem key={id} value={id}>
											{label}
										</SelectItem>
									))}
								</SelectContent>
							</Select>
							{missingWorkspace && <FieldError match>Choose a workspace.</FieldError>}
						</Field>
						<ResearchDayFields
							value={days}
							onChange={setDays}
							unknownFirstDayMeans="Reserves every day through the last day."
							error={error}
							submitted={submitted}
						/>
					</FieldGroup>
				</DialogBody>
				<DialogFooter>
					<DialogClose render={<Button type="button" variant="outline" />}>Cancel</DialogClose>
					<Button type="submit">Reserve days</Button>
				</DialogFooter>
			</DialogForm>
		</DialogContent>
	);
}
