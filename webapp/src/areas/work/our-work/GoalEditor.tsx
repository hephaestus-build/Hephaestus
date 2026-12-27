import { Link } from "@tanstack/react-router";
import { InfoIcon } from "lucide-react";
import { useState } from "react";

import type { PersonalGoal } from "@/api/types.gen";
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
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { Textarea } from "@/components/ui/textarea";
import { hasText } from "@/lib/text";

/** The server's limit for the goal's words (ADR 0157 decision 2). */
const MAX_WORDS = 500;

/** The choice of no workspace. No workspace address is a single dash. */
const NOWHERE = "-";

/** A workspace of the person, by its address and its name. */
export interface GoalWorkspace {
	workspaceSlug: string;
	workspaceName: string;
}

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
			/** The workspaces that the person can choose for the goal. */
			workspaces: readonly GoalWorkspace[];
			/** The workspaces could not load. The person can still forget the goal, but a save could change where it is used. */
			workspacesFailed?: { error: unknown; pending: boolean; onRetry: () => void };
			/** The workspace that a first goal starts with: the one that the person has open. */
			openWorkspaceSlug?: string;
			/** The write in flight. */
			pending?: "save" | "forget";
			/** The last write was refused because the goal changed elsewhere, and `goal` is the reloaded one. */
			stale?: boolean;
			/** The last write failed for another reason. */
			failed?: GoalWriteFailure;
	  };

export interface GoalEditorProps {
	state: GoalEditorState;
	/** Without a workspace, no answer uses the goal. */
	onSave: (revision: number, words: string, workspaceSlug: string | undefined) => void;
	onForget: (revision: number) => void;
}

/** The person's own goal: see it, save or edit it, choose where answers use it, and forget it. */
export function GoalEditor({ state, onSave, onForget }: GoalEditorProps) {
	return (
		<section aria-labelledby="goal-heading" className="max-w-2xl space-y-4">
			<div className="space-y-1">
				<h2 id="goal-heading" className="type-display text-xl">
					Your goal
				</h2>
				<p className="text-sm text-muted-foreground">
					What you want to get better at, in your own words. Only you can see it. In the workspace
					that you choose, the AI model that answers your private questions in the app reads it. No
					review or answer to a team contains it.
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
					title="We could not show your goal"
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
	const { goal, workspaces, workspacesFailed, openWorkspaceSlug, pending, stale, failed } = state;
	const savedWords = goal.words ?? "";
	// A first goal starts with the open workspace. A saved goal shows where it is used, also when that is nowhere.
	// The wire sends a missing workspace as null.
	const usedInSlug = goal.usedIn?.workspaceSlug;
	const savedPlace = usedInSlug ?? (savedWords === "" ? openWorkspaceSlug : undefined) ?? NOWHERE;
	const [chosenPlace, setChosenPlace] = useState<string>();
	const place = chosenPlace ?? savedPlace;
	const places = [
		...workspaces,
		// The list can load after the goal, or fail.
		...(goal.usedIn && !workspaces.some((item) => item.workspaceSlug === usedInSlug)
			? [goal.usedIn]
			: []),
	];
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
		setChosenPlace(undefined);
		setSent(undefined);
		// A Forget confirmed now would forget a goal that the person has not seen.
		setConfirmingForget(false);
	}
	const changed = stale === true || changedElsewhere;
	const trimmed = words.trim();
	const canSave =
		workspacesFailed === undefined &&
		trimmed !== "" &&
		(trimmed !== savedWords || place !== savedPlace);
	const unused = savedWords !== "" && usedInSlug === undefined;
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
						onSave(goal.revision, trimmed, place === NOWHERE ? undefined : place);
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
								Hephaestus removed its words. Answers that used it stay in your conversation. To set
								a goal again, write a new one.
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
				{workspacesFailed !== undefined && (
					<QueryErrorAlert
						error={workspacesFailed.error}
						title="We could not load your workspaces, so you cannot save now"
						pending={workspacesFailed.pending}
						onRetry={workspacesFailed.onRetry}
					/>
				)}
				{workspacesFailed === undefined && places.length > 0 && (
					<Field>
						<FieldLabel htmlFor="goal-place">Use it in private answers in</FieldLabel>
						<Select
							id="goal-place"
							items={[
								...places.map((item) => ({
									value: item.workspaceSlug,
									label: item.workspaceName,
								})),
								{ value: NOWHERE, label: "No workspace" },
							]}
							value={place}
							onValueChange={(next) => setChosenPlace(next ?? undefined)}
							disabled={pending !== undefined}
						>
							<SelectTrigger className="w-full sm:w-72">
								<SelectValue />
							</SelectTrigger>
							<SelectContent aria-label="Workspaces">
								{places.map((item) => (
									<SelectItem key={item.workspaceSlug} value={item.workspaceSlug}>
										{item.workspaceName}
									</SelectItem>
								))}
								<SelectItem value={NOWHERE}>No workspace</SelectItem>
							</SelectContent>
						</Select>
						<FieldDescription>
							{unused
								? "No answer uses your goal now. To use it, choose a workspace and save."
								: "Answers in other workspaces and in Slack do not use it."}
						</FieldDescription>
					</Field>
				)}
				{workspacesFailed === undefined && places.length === 0 && (
					<p className="text-sm text-muted-foreground">
						{unused ? "No answer uses your goal now. " : ""}
						Answers can use a goal when you are in an active workspace.
					</p>
				)}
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
				{savedWords !== "" && (
					<p className="text-sm text-muted-foreground">
						When you change or forget your goal, answers that used it stay in the conversation of
						their workspace. Later answers there can build on them. To remove them, delete them in
						that conversation.{" "}
						{goal.usedIn && (
							<Link
								to="/w/$workspaceSlug/conversation"
								params={{ workspaceSlug: goal.usedIn.workspaceSlug }}
								className="underline underline-offset-4"
							>
								Open the conversation in {goal.usedIn.workspaceName}
							</Link>
						)}
					</p>
				)}
			</form>
			{/* Beside the form, not in it: the dialog's own buttons would nest a form inside this one. */}
			<AlertDialog open={confirmingForget} onOpenChange={setConfirmingForget}>
				<AlertDialogContent>
					<AlertDialogHeader>
						<AlertDialogTitle>Forget your goal?</AlertDialogTitle>
						<AlertDialogDescription>
							Hephaestus removes its words from your account, and new answers do not use it. Answers
							that already used it stay in your conversation. You cannot undo this. To set a goal
							again, write a new one.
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
