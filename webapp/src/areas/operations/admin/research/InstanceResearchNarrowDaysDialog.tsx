import { PlusIcon } from "lucide-react";
import { type SubmitEvent, useId, useState } from "react";

import type { ResearchDays } from "@/api/types.gen";
import { isoDay } from "@/areas/operations/lib/research-release";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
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
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldError,
	FieldGroup,
	FieldLabel,
	FieldLegend,
	FieldSet,
	FieldTitle,
} from "@/components/ui/field";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { hasText } from "@/lib/text";

import { reservedDaysLabel } from "./research-labels";
import {
	completeRange,
	isReversed,
	NO_DAYS,
	type ResearchDayRange,
	ResearchDayFields,
	startsBefore1970,
	type TypedResearchDays,
} from "./ResearchDayFields";

type Stays = "SOME" | "NONE";

const STAYS_OPTIONS = [
	{
		value: "SOME",
		title: "Only the days of missing exports",
		description:
			"The incident record names them. This period can hold more than one missing export.",
	},
	{
		value: "NONE",
		title: "No day",
		description: "No export of this workspace is missing for this period.",
	},
] as const satisfies { value: Stays; title: string; description: string }[];

export interface InstanceResearchNarrowDaysDialogProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	workspaceLabel: string;
	/** The period as the server lists it now. */
	reserved: ResearchDays;
	/** The days that stay reserved, one range for each missing export. None makes every day available. */
	onNarrow: (keep: ResearchDayRange[]) => void;
}

/**
 * Makes days available that are reserved without an export record. Hephaestus cannot know which
 * exports are missing, so the dialog asks for a statement and never claims to check it.
 */
export function InstanceResearchNarrowDaysDialog({
	open,
	onOpenChange,
	...form
}: InstanceResearchNarrowDaysDialogProps) {
	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			{open && <NarrowForm {...form} onDone={() => onOpenChange(false)} />}
		</Dialog>
	);
}

/** Why these days cannot stay reserved in place of the period, or nothing while they can. */
function daysError(
	keep: TypedResearchDays,
	first: string | undefined,
	last: string,
): string | undefined {
	if (isReversed(keep)) {
		return "The last day cannot come before the first day.";
	}
	const keptFirst = keep.firstDayUnknown ? undefined : keep.firstDay;
	if ((first !== undefined && hasText(keptFirst) && keptFirst < first) || keep.lastDay > last) {
		return "Keep only days that are reserved now.";
	}
	if (startsBefore1970(keep)) {
		return "Choose days from 1970 on.";
	}
	if (keptFirst === first && keep.lastDay === last) {
		return "These are all the reserved days. Keep only a part of them.";
	}
	return undefined;
}

function NarrowForm({
	workspaceLabel,
	reserved,
	onNarrow,
	onDone,
}: Omit<InstanceResearchNarrowDaysDialogProps, "open" | "onOpenChange"> & { onDone: () => void }) {
	const id = useId();
	const first = reserved.firstDay === undefined ? undefined : isoDay(reserved.firstDay);
	const last = isoDay(reserved.lastDay);
	const [stays, setStays] = useState<Stays | undefined>();
	// Each range keeps its number, so removing one leaves what was typed in the others. A period without
	// a first day starts as one, so a change of only the last day does not cut off its beginning.
	const [exports, setExports] = useState([
		{ number: 1, days: { ...NO_DAYS, firstDayUnknown: first === undefined } },
	]);
	const addButtonId = `${id}-add`;
	const keepFocusInForm = useFocusOnLeave(addButtonId);
	const [attested, setAttested] = useState(false);
	const [submitted, setSubmitted] = useState(false);

	const missingStays = submitted && stays === undefined;
	const missingAttestation = submitted && !attested;

	function submit(event: SubmitEvent<HTMLFormElement>) {
		event.preventDefault();
		setSubmitted(true);
		const keep: ResearchDayRange[] = [];
		if (stays === "SOME") {
			for (const { days } of exports) {
				const range = completeRange(days);
				if (range === undefined || daysError(days, first, last) !== undefined) {
					return;
				}
				keep.push(range);
			}
		}
		if (stays === undefined || !attested) {
			return;
		}
		onNarrow(keep);
		onDone();
	}

	return (
		<DialogContent>
			<DialogForm onSubmit={submit}>
				<DialogHeader>
					<DialogTitle>Change reserved days</DialogTitle>
					<DialogDescription>
						{workspaceLabel}: {reservedDaysLabel(reserved)}. A new export can include the days that
						you make available, unless a recorded export already includes them.
					</DialogDescription>
				</DialogHeader>
				<DialogBody className="py-1">
					<FieldGroup>
						<FieldSet data-invalid={missingStays}>
							<FieldLegend variant="label">Which days stay reserved?</FieldLegend>
							<RadioGroup
								value={stays ?? null}
								onValueChange={setStays}
								aria-invalid={missingStays}
							>
								{STAYS_OPTIONS.map(({ value, title, description }) => (
									<FieldLabel key={value} htmlFor={`${id}-${value}`}>
										<Field orientation="horizontal">
											<RadioGroupItem
												id={`${id}-${value}`}
												value={value}
												aria-labelledby={`${id}-${value}-title`}
											/>
											<FieldContent>
												<FieldTitle id={`${id}-${value}-title`}>{title}</FieldTitle>
												<FieldDescription>{description}</FieldDescription>
											</FieldContent>
										</Field>
									</FieldLabel>
								))}
							</RadioGroup>
							{missingStays && (
								<div role="alert" className="text-sm font-normal text-destructive">
									Choose which days stay reserved.
								</div>
							)}
						</FieldSet>
						{stays === "SOME" && (
							<>
								{exports.map(({ number, days }) => (
									<FieldSet key={number}>
										<FieldLegend variant="label">Missing export {number}</FieldLegend>
										<ResearchDayFields
											value={days}
											onChange={(changed) =>
												setExports((current) =>
													current.map((entry) =>
														entry.number === number ? { number, days: changed } : entry,
													),
												)
											}
											error={daysError(days, first, last)}
											submitted={submitted}
											unknownFirstDayMeans={
												first === undefined
													? "Every day through the last day stays reserved."
													: undefined
											}
										/>
										{exports.length > 1 && (
											<Button
												ref={keepFocusInForm}
												type="button"
												variant="outline"
												size="sm"
												className="self-start"
												aria-label={`Remove missing export ${number}`}
												onClick={() =>
													setExports((current) =>
														current.filter((entry) => entry.number !== number),
													)
												}
											>
												Remove
											</Button>
										)}
									</FieldSet>
								))}
								<Button
									id={addButtonId}
									type="button"
									variant="outline"
									className="self-start"
									onClick={() =>
										setExports((current) => [
											...current,
											{
												number: (current.at(-1)?.number ?? 0) + 1,
												days: NO_DAYS,
											},
										])
									}
								>
									<PlusIcon data-icon="inline-start" aria-hidden />
									Add missing export
								</Button>
							</>
						)}
						<Field orientation="horizontal" invalid={missingAttestation}>
							<Checkbox checked={attested} onCheckedChange={setAttested} />
							<FieldContent>
								<FieldLabel>
									No missing export of this workspace includes the days that I make available.
								</FieldLabel>
								{missingAttestation && (
									<FieldError match>Confirm this before you change the days.</FieldError>
								)}
							</FieldContent>
						</Field>
					</FieldGroup>
				</DialogBody>
				<DialogFooter>
					<DialogClose render={<Button type="button" variant="outline" />}>Cancel</DialogClose>
					<Button type="submit">Change days</Button>
				</DialogFooter>
			</DialogForm>
		</DialogContent>
	);
}
