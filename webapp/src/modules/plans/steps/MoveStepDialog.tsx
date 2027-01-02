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

import { dateText, daysLaterText, type PersonalStep } from "./own-program";

/** The most days that one step moves: `SetOwnStepRequestDTO`. */
const MOST_DAYS = 365;

export interface MoveStepDialogProps {
	/** The step that the person moves; `null` keeps the dialog closed. */
	step: Pick<PersonalStep, "step" | "name" | "originallyDueOn" | "daysLater"> | null;
	pending: boolean;
	/** Why the server refused the last try. */
	error?: unknown;
	onSave: (daysLater: number) => void;
	onClose: () => void;
}

/** Moves one step some days later, for the person alone. */
export function MoveStepDialog({ step, onClose, ...rest }: MoveStepDialogProps) {
	return (
		<Dialog
			open={step !== null}
			onOpenChange={(open) => {
				if (!open) {
					onClose();
				}
			}}
		>
			{step !== null && <MoveContent key={step.step} step={step} {...rest} />}
		</Dialog>
	);
}

function MoveContent({
	step: { name, originallyDueOn, daysLater },
	pending,
	error,
	onSave,
}: Omit<MoveStepDialogProps, "step" | "onClose"> & {
	step: NonNullable<MoveStepDialogProps["step"]>;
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
						Move this step for yourself. If the program changes the due date, yours moves by the
						same amount.
					</DialogDescription>
				</DialogHeader>
				<DialogBody className="space-y-4 py-1">
					<Field invalid={tried && !valid}>
						<FieldLabel>Days after the original due date</FieldLabel>
						<NumberInput value={days} onValueChange={setDays} disabled={pending}>
							<NumberInputControl
								// oxlint-disable-next-line jsx-a11y/no-autofocus -- The dialog opens to collect this one number and holds no other writable control.
								autoFocus
							/>
						</NumberInput>
						<FieldDescription aria-live="polite" aria-atomic="true" className="tabular-nums">
							Originally due {dateText(originallyDueOn)}.
							{valid && ` Your due date will be ${daysLaterText(originallyDueOn, days)}.`}
						</FieldDescription>
						{tried && !valid && (
							<FieldError match>Enter a whole number of days from 1 to {MOST_DAYS}.</FieldError>
						)}
					</Field>
					{error != null && <QueryErrorAlert title="We could not move the step" error={error} />}
				</DialogBody>
				<DialogFooter>
					<DialogClose render={<Button type="button" variant="outline" />}>Cancel</DialogClose>
					<Button
						type="submit"
						pending={pending}
						data-agent-confirm={`Moves ${name} for you alone.`}
					>
						{pending ? "Saving…" : "Move step"}
					</Button>
				</DialogFooter>
			</DialogForm>
		</DialogContent>
	);
}
