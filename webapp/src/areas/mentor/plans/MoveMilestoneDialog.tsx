import { type SubmitEvent, useState } from "react";

import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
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
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { NumberInput, NumberInputControl } from "@/components/ui/number-input";

import { dateText, daysLaterText, type PersonalMilestone } from "./own-plan";

/** The most days that one milestone moves: `SetOwnMilestoneRequestDTO`. */
const MOST_DAYS = 365;

export interface MoveMilestoneDialogProps {
	/** The milestone that the person moves; `null` keeps the dialog closed. */
	milestone: Pick<PersonalMilestone, "milestone" | "name" | "planDate" | "daysLater"> | null;
	pending: boolean;
	/** Why the server refused the last try. */
	error?: unknown;
	onSave: (daysLater: number) => void;
	onClose: () => void;
}

/** Moves one milestone some days later, for the person alone. */
export function MoveMilestoneDialog({ milestone, onClose, ...rest }: MoveMilestoneDialogProps) {
	return (
		<Dialog
			open={milestone !== null}
			onOpenChange={(open) => {
				if (!open) {
					onClose();
				}
			}}
		>
			{milestone !== null && (
				<MoveContent key={milestone.milestone} milestone={milestone} {...rest} />
			)}
		</Dialog>
	);
}

function MoveContent({
	milestone: { name, planDate, daysLater },
	pending,
	error,
	onSave,
}: Omit<MoveMilestoneDialogProps, "milestone" | "onClose"> & {
	milestone: NonNullable<MoveMilestoneDialogProps["milestone"]>;
}) {
	const [days, setDays] = useState(daysLater > 0 ? daysLater : null);
	const [tried, setTried] = useState(false);
	const valid = days !== null && Number.isInteger(days) && days >= 1 && days <= MOST_DAYS;

	function submit(event: SubmitEvent<HTMLFormElement>) {
		event.preventDefault();
		setTried(true);
		if (valid && !pending) {
			onSave(days);
		}
	}

	return (
		<DialogContent>
			<DialogForm onSubmit={submit}>
				<DialogHeader>
					<DialogTitle className="wrap-anywhere">Move “{name}”</DialogTitle>
					<DialogDescription>
						Only your date changes. If the plan date changes later, your date shifts by the same
						number of days.
					</DialogDescription>
				</DialogHeader>
				<DialogBody className="space-y-4 py-1">
					<Field invalid={tried && !valid}>
						<FieldLabel>Days later than the plan</FieldLabel>
						<NumberInput value={days} onValueChange={setDays} disabled={pending}>
							<NumberInputControl
								// oxlint-disable-next-line jsx-a11y/no-autofocus -- The dialog opens to collect this one number and holds no other writable control.
								autoFocus
							/>
						</NumberInput>
						<FieldDescription aria-live="polite" aria-atomic="true" className="tabular-nums">
							The plan’s date is {dateText(planDate)}.
							{valid && ` Your date will be ${daysLaterText(planDate, days)}.`}
						</FieldDescription>
						{tried && !valid && (
							<FieldError match>Enter a whole number of days from 1 to {MOST_DAYS}.</FieldError>
						)}
					</Field>
					{error != null && <QueryErrorAlert title="Couldn’t move the milestone" error={error} />}
				</DialogBody>
				<DialogFooter>
					<DialogClose render={<Button type="button" variant="outline" />}>Cancel</DialogClose>
					<Button
						type="submit"
						pending={pending}
						data-agent-confirm={`Changes your date for ${name}. The plan date stays the same.`}
					>
						{pending ? "Saving…" : "Move milestone"}
					</Button>
				</DialogFooter>
			</DialogForm>
		</DialogContent>
	);
}
