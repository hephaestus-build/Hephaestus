import { type SubmitEvent, useId, useState } from "react";

import {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldError,
	FieldLabel,
	FieldLegend,
	FieldSet,
	FieldTitle,
} from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";

const CONFIRM_PHRASE = "ERASE";

/**
 * What the administrator says about the copies outside Hephaestus that the preview lists. `none` when it lists none.
 * `unconfirmed` finishes the erasure and records that one copy or more may still exist.
 */
export type ExternalCopiesResolution = "none" | "removed" | "unconfirmed";

export interface InstancePersonDataEraseDialogProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	/** A failed job resumes from its first unfinished store. */
	resume: boolean;
	/** What Hephaestus calls the person: the account name and the logins. Empty if it knows none. */
	names: string[];
	/** Copies outside Hephaestus, such as provider comments and Slack replies, that the erasure cannot remove. */
	externalDeliveryCount: number;
	onConfirm: (resolution: ExternalCopiesResolution) => void;
}

/** Closes on confirm; the page reports the outcome (ADR 0027). */
export function InstancePersonDataEraseDialog({
	open,
	onOpenChange,
	resume,
	names,
	externalDeliveryCount,
	onConfirm,
}: InstancePersonDataEraseDialogProps) {
	const id = useId();
	const [confirmText, setConfirmText] = useState("");
	const [choice, setChoice] = useState<"removed" | "unconfirmed" | undefined>();
	const [submitted, setSubmitted] = useState(false);
	const needsResolution = externalDeliveryCount > 0;
	const phraseMatches = confirmText.trim() === CONFIRM_PHRASE;
	const phraseMismatch = submitted && !phraseMatches;
	const resolutionMissing = submitted && needsResolution && choice === undefined;

	function handleOpenChange(next: boolean) {
		if (!next) {
			setConfirmText("");
			setChoice(undefined);
			setSubmitted(false);
		}
		onOpenChange(next);
	}

	function confirm(event: SubmitEvent<HTMLFormElement>) {
		event.preventDefault();
		setSubmitted(true);
		const resolution = needsResolution ? choice : "none";
		if (!phraseMatches || resolution === undefined) {
			return;
		}
		onConfirm(resolution);
		handleOpenChange(false);
	}

	const options = [
		{
			value: "removed",
			title:
				externalDeliveryCount === 1
					? "I removed the listed copy"
					: `I removed all ${externalDeliveryCount} listed copies`,
			description: "Hephaestus records that every listed copy is gone.",
		},
		{
			value: "unconfirmed",
			title: "I could not confirm that every copy is gone",
			description:
				"For example, you did not find a Slack reply, or you cannot open the work that Hephaestus could not check. The erasure finishes, and Hephaestus records that a copy may still exist. Keep what you found for each copy in your incident record.",
		},
	] as const;

	return (
		<AlertDialog open={open} onOpenChange={handleOpenChange}>
			<AlertDialogContent>
				<AlertDialogHeader>
					<AlertDialogTitle>
						{resume ? "Resume erasure?" : "Permanently erase this person’s data?"}
					</AlertDialogTitle>
					<AlertDialogDescription>
						{resume
							? "Stores that were already erased stay erased. The job continues with the remaining stores. Other people also lose the answers from Hephaestus that could have used this data. With the default retention, those go back up to 400 days."
							: "This erases or anonymizes the data of this person in every store and blocks further processing of these identities. Other people also lose the answers from Hephaestus that could have used this data. With the default retention, those go back up to 400 days. You cannot undo this."}
					</AlertDialogDescription>
				</AlertDialogHeader>
				{names.length > 0 ? (
					<section aria-labelledby={`${id}-person`} className="space-y-1 text-sm">
						<h3 id={`${id}-person`} className="font-medium">
							Person
						</h3>
						<ul>
							{names.map((name) => (
								<li key={name} className="break-all">
									{name}
								</li>
							))}
						</ul>
					</section>
				) : (
					<p className="text-sm">
						Hephaestus knows no name and no login of this person. Compare the IDs on the page with
						the ones in the request.
					</p>
				)}
				<form onSubmit={confirm} className="grid gap-4">
					{needsResolution && (
						<FieldSet data-invalid={resolutionMissing}>
							<FieldLegend id={`${id}-resolution-legend`} variant="label">
								What happened to the listed copies?
							</FieldLegend>
							<FieldDescription id={`${id}-resolution-detail`}>
								Erasure does not remove copies outside Hephaestus. Remove each one first.
							</FieldDescription>
							<RadioGroup
								value={choice ?? null}
								onValueChange={setChoice}
								aria-labelledby={`${id}-resolution-legend`}
								aria-invalid={resolutionMissing}
								aria-describedby={
									resolutionMissing
										? `${id}-resolution-detail ${id}-resolution-error`
										: `${id}-resolution-detail`
								}
							>
								{options.map((option) => (
									<FieldLabel key={option.value} htmlFor={`${id}-${option.value}`}>
										<Field orientation="horizontal">
											<RadioGroupItem
												id={`${id}-${option.value}`}
												value={option.value}
												aria-labelledby={`${id}-${option.value}-title`}
											/>
											<FieldContent>
												<FieldTitle id={`${id}-${option.value}-title`}>{option.title}</FieldTitle>
												<FieldDescription>{option.description}</FieldDescription>
											</FieldContent>
										</Field>
									</FieldLabel>
								))}
							</RadioGroup>
							{resolutionMissing && (
								<div
									role="alert"
									className="text-sm font-normal text-destructive"
									id={`${id}-resolution-error`}
								>
									Choose what happened to the listed copies.
								</div>
							)}
						</FieldSet>
					)}
					<Field invalid={phraseMismatch}>
						<FieldLabel>
							Enter <span className="font-mono font-medium">{CONFIRM_PHRASE}</span> to confirm
						</FieldLabel>
						<Input
							value={confirmText}
							onChange={(event) => setConfirmText(event.target.value)}
							autoComplete="off"
							autoCapitalize="off"
							spellCheck={false}
						/>
						{phraseMismatch && <FieldError match>Enter {CONFIRM_PHRASE} exactly.</FieldError>}
					</Field>
					<AlertDialogFooter>
						<AlertDialogCancel>Cancel</AlertDialogCancel>
						<AlertDialogAction type="submit" variant="destructive">
							{resume ? "Resume erasure" : "Erase data"}
						</AlertDialogAction>
					</AlertDialogFooter>
				</form>
			</AlertDialogContent>
		</AlertDialog>
	);
}
