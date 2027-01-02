import { useState } from "react";

import type { DisputeAbout } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Textarea } from "@/components/ui/textarea";
import { WORK_READERS_SEE_REASON } from "@/domain/reviews/dispute-readers";
import { hasText } from "@/lib/text";

import { Choices } from "./Choices";
import { REASON_MAX_LENGTH } from "./dispute-defs";

const ABOUT: Record<DisputeAbout, string> = {
	ANSWER: "The answer is wrong",
	CRITERION: "The question is unclear",
	COVERAGE: "Something was missed",
	PERSON: "It names the wrong person",
	CLAIM: "The Finding is wrong",
	EVIDENCE: "The quote does not show it",
};

export interface DisputeFormProps {
	/** What the form is about, for its accessible name. */
	subject: string;
	/** What the reader can dispute, the most likely one first. */
	about: readonly [DisputeAbout, ...DisputeAbout[]];
	pending?: boolean;
	onSave: (about: DisputeAbout, reason: string) => void;
	onCancel: () => void;
}

/** A reader says what is wrong with a Check or a Finding, and why. */
export function DisputeForm({
	subject,
	about,
	pending = false,
	onSave,
	onCancel,
}: DisputeFormProps) {
	const [chosen, setChosen] = useState<DisputeAbout>(about[0]);
	const [reason, setReason] = useState("");
	return (
		<form
			aria-label={`Dispute: ${subject}`}
			className="flex flex-col gap-4 rounded-lg bg-sidebar px-4 py-3"
			onSubmit={(event) => {
				event.preventDefault();
				onSave(chosen, reason.trim());
			}}
		>
			<Choices
				legend="What is wrong?"
				options={about.map((value) => ({ value, label: ABOUT[value] }))}
				value={chosen}
				onValueChange={setChosen}
				disabled={pending}
			/>
			<Field>
				<FieldLabel>Why?</FieldLabel>
				<Textarea
					value={reason}
					onChange={(event) => setReason(event.target.value)}
					maxLength={REASON_MAX_LENGTH}
					disabled={pending}
				/>
				<FieldDescription>{WORK_READERS_SEE_REASON}</FieldDescription>
			</Field>
			<div className="flex flex-wrap justify-end gap-2">
				<Button type="button" variant="ghost" disabled={pending} onClick={onCancel}>
					Cancel
				</Button>
				<Button type="submit" pending={pending} disabled={!hasText(reason.trim())}>
					{pending ? "Saving…" : "Dispute"}
				</Button>
			</div>
		</form>
	);
}
