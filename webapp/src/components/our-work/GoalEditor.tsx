import { InfoIcon } from "lucide-react";
import { useState } from "react";

import type { PersonalGoal } from "@tumaet/hephaestus-sdk/generated/types.gen";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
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
import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";
import { Textarea } from "@/components/ui/textarea";
import { hasText } from "@/lib/text";

/** The server's limit for the goal's words (ADR 0157 decision 2). */
const MAX_WORDS = 500;

export interface GoalWriteFailure {
	action: "save" | "forget";
	error: unknown;
}

export type GoalEditorState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			/** A goal never saved has revision 0 and no words; a forgotten goal has a later revision and no words. */
			goal: PersonalGoal;
			/** The write in flight. */
			pending?: "save" | "forget";
			/** The last write was refused because the goal changed elsewhere, and `goal` is the reloaded one. */
			stale?: boolean;
			/** The last write failed for another reason. */
			failed?: GoalWriteFailure;
	  };

export interface GoalEditorProps {
	state: GoalEditorState;
	onSave: (revision: number, words: string) => void;
	onForget: (revision: number) => void;
}

/** The person's own goal: see it, save or edit it, and forget it. */
export function GoalEditor({ state, onSave, onForget }: GoalEditorProps) {
	return (
		<section aria-labelledby="goal-heading" className="max-w-2xl space-y-4">
			<div className="space-y-1">
				<h2 id="goal-heading" className="text-xl font-semibold">
					Your goal
				</h2>
				<p className="text-sm text-muted-foreground">
					What you want to get better at, in your own words. Only you can see it. Hephaestus can use
					it to help you, and never shows it to a workspace or a team.
				</p>
			</div>
			{state.status === "loading" && (
				<div className="space-y-3">
					<Skeleton className="h-4 w-56" />
					<Skeleton className="h-20 w-full" />
					<Skeleton className="h-8 w-24" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					error={state.error}
					title="We could not load your goal"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && <GoalForm state={state} onSave={onSave} onForget={onForget} />}
		</section>
	);
}

function GoalForm({
	state,
	onSave,
	onForget,
}: Omit<GoalEditorProps, "state"> & { state: Extract<GoalEditorState, { status: "ready" }> }) {
	const { goal, pending, stale, failed } = state;
	const savedWords = goal.words ?? "";
	const [words, setWords] = useState(savedWords);
	const [shown, setShown] = useState({ revision: goal.revision, words: savedWords });
	const [changedElsewhere, setChangedElsewhere] = useState(false);
	const [confirmingForget, setConfirmingForget] = useState(false);
	/** The words of this form's last write: what a Save sent, or "" for a Forget. */
	const [sent, setSent] = useState<string>();
	if (goal.revision !== shown.revision) {
		// A new revision replaces the field. An edit that neither the old nor the new goal holds was not saved, so the
		// page says so: a refetch, from focus or from a recovered session, must not drop it without a word. A revision
		// that holds what this form just sent is the person's own write, even when they edited the field before Forget.
		const edit = words.trim();
		const ownWrite = sent === savedWords;
		setChangedElsewhere(!ownWrite && edit !== shown.words && edit !== savedWords);
		setShown({ revision: goal.revision, words: savedWords });
		setWords(savedWords);
		setSent(undefined);
		// A Forget confirmed now would forget a goal that the person has not seen.
		setConfirmingForget(false);
	}
	const changed = stale === true || changedElsewhere;
	const trimmed = words.trim();
	const canSave = trimmed !== "" && trimmed !== savedWords;
	// The wire sends a forgotten goal's words as null.
	const forgotten = !hasText(goal.words) && goal.revision > 0;
	let saveLabel = savedWords === "" ? "Save goal" : "Save changes";
	if (pending === "save") {
		saveLabel = "Saving…";
	}

	return (
		<>
			<form
				className="space-y-4"
				onSubmit={(event) => {
					event.preventDefault();
					if (canSave && pending === undefined) {
						setChangedElsewhere(false);
						setSent(trimmed);
						onSave(goal.revision, trimmed);
					}
				}}
			>
				{changed && (
					<Alert variant="warning" role="alert">
						<InfoIcon />
						<AlertTitle>Your goal changed elsewhere</AlertTitle>
						<AlertDescription>
							Hephaestus did not apply your change. This is your saved goal now. Check it, then try
							again if you still want the change.
						</AlertDescription>
					</Alert>
				)}
				<AlertRegion>
					{forgotten && !changed && (
						<Alert>
							<InfoIcon />
							<AlertTitle>You forgot your goal</AlertTitle>
							<AlertDescription>
								Hephaestus removed its words and no longer uses them. To set a goal again, write a
								new one.
							</AlertDescription>
						</Alert>
					)}
				</AlertRegion>
				<Field>
					<FieldLabel>What do you want to get better at?</FieldLabel>
					<Textarea
						value={words}
						onChange={(event) => {
							setWords(event.target.value);
							// A new edit ends any write this form sent: one that failed, or a Forget whose sign-in was cancelled,
							// must not make a later change elsewhere count as the person's own.
							setSent(undefined);
						}}
						placeholder="For example: write review comments that say why."
						maxLength={MAX_WORDS}
						rows={3}
						readOnly={pending !== undefined}
					/>
					<FieldDescription>Up to {MAX_WORDS} characters.</FieldDescription>
				</Field>
				{failed !== undefined && (
					<QueryErrorAlert
						error={failed.error}
						title={
							failed.action === "save"
								? "We could not save your goal"
								: "We could not forget your goal"
						}
					/>
				)}
				<div className="flex flex-wrap gap-2">
					<Button type="submit" disabled={!canSave} pending={pending === "save"}>
						{saveLabel}
					</Button>
					{savedWords !== "" && (
						<Button
							type="button"
							variant="outline"
							disabled={pending === "save"}
							pending={pending === "forget"}
							onClick={() => setConfirmingForget(true)}
						>
							{pending === "forget" ? "Forgetting…" : "Forget goal"}
						</Button>
					)}
				</div>
			</form>
			{/* Beside the form, not in it: the dialog's own buttons would nest a form inside this one. */}
			<AlertDialog open={confirmingForget} onOpenChange={setConfirmingForget}>
				<AlertDialogContent>
					<AlertDialogHeader>
						<AlertDialogTitle>Forget your goal?</AlertDialogTitle>
						<AlertDialogDescription>
							Hephaestus removes its words from your account and stops using them. You cannot undo
							this. To set a goal again, write a new one.
						</AlertDialogDescription>
					</AlertDialogHeader>
					<AlertDialogFooter>
						<AlertDialogCancel>Cancel</AlertDialogCancel>
						<AlertDialogAction
							variant="destructive"
							onClick={() => {
								setConfirmingForget(false);
								setChangedElsewhere(false);
								setSent("");
								onForget(goal.revision);
							}}
						>
							Forget goal
						</AlertDialogAction>
					</AlertDialogFooter>
				</AlertDialogContent>
			</AlertDialog>
		</>
	);
}
