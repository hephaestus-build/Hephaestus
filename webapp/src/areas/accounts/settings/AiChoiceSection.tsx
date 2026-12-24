import { type SubmitEvent, useId, useState } from "react";

import {
	PersonalUseControl,
	type PersonalUseControlProps,
} from "@/areas/accounts/settings/PersonalUseControl";
import { AiChoiceCards } from "@/areas/workspaces/onboarding/AiChoiceCards";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import type { MemberAiChoice } from "@/components/practice-vocabulary/data-handling-defs";
import { Button } from "@/components/ui/button";
import { Field, FieldDescription } from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";

export interface AiChoiceSectionProps {
	/** The saved answer; `undefined` pre-selects nothing. */
	choice: MemberAiChoice | undefined;
	onSave: (choice: MemberAiChoice) => void;
	pending?: boolean;
	loading?: boolean;
	isError?: boolean;
	error?: unknown;
	onRetry?: () => void;
	retryPending: boolean;
	/** Whether the choice also covers questions outside a workspace, under the form; absent until it is read. */
	personalUse?: PersonalUseControlProps;
}

export function AiChoiceSection({
	choice,
	onSave,
	pending = false,
	loading = false,
	isError = false,
	error,
	onRetry,
	retryPending,
	personalUse,
}: AiChoiceSectionProps) {
	return (
		<section className="space-y-4" aria-labelledby="ai-choice-heading">
			<div className="space-y-1">
				<h2 id="ai-choice-heading" className="text-xl font-semibold">
					Your AI choice
				</h2>
				<p className="text-sm text-muted-foreground">
					One answer for every workspace you’re in on this Hephaestus instance.
				</p>
			</div>

			{isError ? (
				<QueryErrorAlert
					title="We could not load your AI choice"
					error={error}
					pending={retryPending}
					onRetry={onRetry}
				/>
			) : (
				// Keyed on the saved answer: a refetch that changes it remounts the form with a clean draft.
				<AiChoiceForm
					key={choice ?? "unanswered"}
					choice={choice}
					onSave={onSave}
					pending={pending}
					loading={loading}
				/>
			)}
			{!isError && personalUse !== undefined && <PersonalUseControl {...personalUse} />}
		</section>
	);
}

function AiChoiceForm({
	choice,
	onSave,
	pending,
	loading,
}: Required<Pick<AiChoiceSectionProps, "choice" | "onSave" | "pending" | "loading">>) {
	const [draft, setDraft] = useState<MemberAiChoice>();
	const labelId = useId();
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
			<Field invalidTint="error" disabled={busy} className="flex min-w-0 flex-col gap-4">
				<div>
					<p id={labelId} className="text-base leading-snug font-medium text-pretty">
						Which AI may answer your questions?
					</p>
					<FieldDescription className="text-pretty">
						Your answer covers your own questions to Hephaestus. Practice reviews use the model that
						each workspace chose. With In-house, reviews of the work that you submit also run only
						on a model that your organization runs. Where a workspace has none, your work gets no
						review there. A review of a teammate’s work can still send a commit or a comment of
						yours to the workspace’s model. The reviews of a team project use the workspace’s model,
						whatever you choose. No AI stops all reviews of your work. Cloud also allows in-house
						models. Each workspace shows the models it runs for your answer.
					</FieldDescription>
				</div>
				{loading ? (
					<div className="grid gap-3 md:grid-cols-3" aria-busy="true">
						<span className="sr-only">Loading your AI choice…</span>
						<Skeleton className="h-64" />
						<Skeleton className="h-64" />
						<Skeleton className="h-64" />
					</div>
				) : (
					<AiChoiceCards labelledBy={labelId} saved={choice} onChoice={setDraft} />
				)}
			</Field>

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
