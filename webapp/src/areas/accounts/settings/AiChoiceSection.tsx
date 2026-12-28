import { type SubmitEvent, useId, useState } from "react";
import type { PanelState } from "@/lib/panel-state";

import {
	PersonalUseControl,
	type PersonalUseControlProps,
} from "@/areas/accounts/settings/PersonalUseControl";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { AiChoiceField } from "@/components/practice-vocabulary/AiChoiceField";
import type { MemberAiChoice } from "@/components/practice-vocabulary/data-handling-defs";
import { Button } from "@/components/ui/button";

export interface AiChoiceSectionProps {
	/** A ready choice can be unanswered. */
	state: PanelState<{ choice: MemberAiChoice | undefined }>;
	onSave: (choice: MemberAiChoice) => void;
	pending?: boolean;
	/** Whether the choice also covers questions outside a workspace, under the form; absent until it is read. */
	personalUse?: PersonalUseControlProps;
}

export function AiChoiceSection({
	state,
	onSave,
	pending = false,
	personalUse,
}: AiChoiceSectionProps) {
	const choice = state.status === "ready" ? state.choice : undefined;
	return (
		<Section title="Your AI choice" size="lg">
			{state.status === "error" ? (
				<QueryErrorAlert title="We could not load your AI choice" {...state} />
			) : (
				// Keyed on the saved answer: a refetch that changes it remounts the form with a clean draft.
				<AiChoiceForm
					key={choice ?? "unanswered"}
					choice={choice}
					onSave={onSave}
					pending={pending}
					loading={state.status === "loading"}
				/>
			)}
			{state.status === "ready" && personalUse !== undefined && (
				<PersonalUseControl {...personalUse} />
			)}
		</Section>
	);
}

function AiChoiceForm({
	choice,
	onSave,
	pending,
	loading,
}: Required<Pick<AiChoiceSectionProps, "onSave" | "pending">> & {
	choice: MemberAiChoice | undefined;
	loading: boolean;
}) {
	const [draft, setDraft] = useState<MemberAiChoice>();
	const hintId = useId();
	const selected = draft ?? choice;
	const changed = selected !== undefined && selected !== choice;
	const busy = pending || loading;

	function submit(event: SubmitEvent<HTMLFormElement>) {
		event.preventDefault();
		if (selected === undefined || !changed || busy) {
			return;
		}
		onSave(selected);
	}

	return (
		<form onSubmit={submit} className="flex w-full min-w-0 flex-col gap-4">
			<AiChoiceField saved={choice} onChoice={setDraft} loading={loading} disabled={pending} />

			<footer className="flex flex-col gap-2 sm:flex-row sm:items-center sm:gap-4">
				<Button
					pending={pending}
					type="submit"
					disabled={!changed || busy}
					aria-describedby={hintId}
					data-agent-hidden
				>
					{pending ? "Saving…" : "Save AI choice"}
				</Button>
				<p id={hintId} className="text-sm text-muted-foreground">
					Applies in all your workspaces. You can change your answer at any time.
				</p>
			</footer>
		</form>
	);
}
