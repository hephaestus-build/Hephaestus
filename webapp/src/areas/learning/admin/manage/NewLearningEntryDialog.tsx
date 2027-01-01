import { useId, useState } from "react";

import { focusFormError } from "@/components/patterns/forms/form-error";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { AlertRegion } from "@/components/ui/alert";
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
	FieldDescription,
	FieldError,
	FieldGroup,
	FieldLabel,
	FieldLegend,
	FieldSet,
} from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { andList, hasText } from "@/lib/text";

import { MAX_NAME_LENGTH } from "./EntryTextEditor";
import type { LearningRef } from "./learning-api";
import { learningKeyProblem, MAX_KEY_LENGTH, proposeLearningKey } from "./learning-key";
import { LEARNING_STATE_DEFS, learningKindName } from "./learning-words";

export interface NewLearningEntry {
	kind: "COMPETENCY" | "PRACTICE";
	key: string;
	name: string;
	/** Of a practice: the keys of the competencies that it stands under. */
	competencies: string[];
}

export interface NewLearningEntryDialogProps {
	/** What the admin creates. The parent keeps it while the dialog closes. */
	kind: "COMPETENCY" | "PRACTICE";
	open: boolean;
	/** Every competency of the workspace, in the order of the workspace. */
	competencies: readonly LearningRef[];
	/** The keys of the workspace, in every state. The server refuses a second entry with one of them. */
	keysInUse: ReadonlySet<string>;
	pending: boolean;
	onOpenChange: (open: boolean) => void;
	/**
	 * Answers whether the entry exists now. The route then opens its page, where the admin writes the
	 * text. A refused entry keeps the dialog open with what the admin typed.
	 */
	onCreate: (entry: NewLearningEntry) => Promise<boolean>;
}

/**
 * The name and the key of a new competency or practice, and the competencies of a new practice. The
 * entry starts as a draft that members do not see.
 */
export function NewLearningEntryDialog({
	open,
	onOpenChange,
	...form
}: NewLearningEntryDialogProps) {
	return (
		<Dialog
			open={open}
			onOpenChange={(next, details) => {
				// A create on its way owns the dialog until its answer: a refusal needs the form.
				if (!next && form.pending) {
					details.cancel();
					return;
				}
				onOpenChange(next);
			}}
		>
			<DialogContent className="sm:max-w-md" showCloseButton={!form.pending}>
				<NewEntryForm key={form.kind} onOpenChange={onOpenChange} {...form} />
			</DialogContent>
		</Dialog>
	);
}

function NewEntryForm({
	kind,
	competencies,
	keysInUse,
	pending,
	onOpenChange,
	onCreate,
}: Omit<NewLearningEntryDialogProps, "open">) {
	const id = useId();
	const [name, setName] = useState("");
	// `null`: the key follows the name until the admin types one.
	const [typedKey, setTypedKey] = useState<string | null>(null);
	const [chosen, setChosen] = useState<readonly LearningRef[]>([]);
	// Another admin can delete a competency while the dialog is open. Its box goes with it.
	const isHere = ({ key }: LearningRef) =>
		competencies.some((competency) => competency.key === key);
	const gone = chosen.filter((competency) => !isHere(competency));
	const [attempted, setAttempted] = useState(false);
	const kindName = learningKindName(kind).toLowerCase();
	const key = typedKey ?? proposeLearningKey(name);
	const problems = {
		name: hasText(name) ? null : `Give the ${kindName} a name.`,
		key: learningKeyProblem(key, keysInUse),
	};
	const shown = attempted ? problems : { name: null, key: null };

	const create = async () => {
		const first = (["name", "key"] as const).find((field) => problems[field] !== null);
		if (first !== undefined) {
			setAttempted(true);
			focusFormError({ fieldId: `${id}-${first}`, message: problems[first] ?? "" });
			return;
		}
		const here = chosen.filter(isHere).map((competency) => competency.key);
		if (await onCreate({ kind, key, name: name.trim(), competencies: here })) {
			onOpenChange(false);
		}
	};

	return (
		<DialogForm
			onSubmit={(event) => {
				event.preventDefault();
				void create();
			}}
		>
			<DialogHeader>
				<DialogTitle>New {kindName}</DialogTitle>
				<DialogDescription>
					It starts as a draft that members do not see. You write its text on the next page.
				</DialogDescription>
			</DialogHeader>
			<DialogBody className="py-1">
				<FieldGroup>
					<Field invalid={shown.name !== null}>
						<FieldLabel>Name</FieldLabel>
						<Input
							id={`${id}-name`}
							ref={(control) => control?.setCustomValidity(shown.name ?? "")}
							value={name}
							onChange={(event) => setName(event.target.value)}
							maxLength={MAX_NAME_LENGTH}
							autoComplete="off"
							required
							disabled={pending}
						/>
						{shown.name !== null && <FieldError match>{shown.name}</FieldError>}
					</Field>
					<Field invalid={shown.key !== null}>
						<FieldLabel>Key</FieldLabel>
						<Input
							id={`${id}-key`}
							ref={(control) => control?.setCustomValidity(shown.key ?? "")}
							value={key}
							onChange={(event) => setTypedKey(event.target.value)}
							maxLength={MAX_KEY_LENGTH}
							autoComplete="off"
							autoCapitalize="none"
							spellCheck={false}
							required
							disabled={pending}
						/>
						<FieldDescription>Part of its address. You cannot change it later.</FieldDescription>
						{shown.key !== null && <FieldError match>{shown.key}</FieldError>}
					</Field>
					{kind === "PRACTICE" && competencies.length > 0 && (
						<FieldSet>
							<FieldLegend variant="label">Competencies</FieldLegend>
							<FieldDescription>
								Members find it under each competency that you choose and that is in use. With none
								of these, it stands under Other.
							</FieldDescription>
							<FieldGroup className="gap-3">
								{competencies.map((competency) => {
									const checkboxId = `${id}-competency-${competency.key}`;
									return (
										<Field key={competency.key} orientation="horizontal">
											<Checkbox
												id={checkboxId}
												checked={chosen.some((other) => other.key === competency.key)}
												disabled={pending}
												onCheckedChange={(checked) =>
													setChosen(
														checked
															? [...chosen, competency]
															: chosen.filter((other) => other.key !== competency.key),
													)
												}
											/>
											<FieldLabel htmlFor={checkboxId} className="font-normal">
												{competency.name}
											</FieldLabel>
											{competency.state !== "ACTIVE" && (
												<StatusBadge def={definitionFor(LEARNING_STATE_DEFS, competency.state)} />
											)}
										</Field>
									);
								})}
							</FieldGroup>
						</FieldSet>
					)}
					<AlertRegion>
						{gone.length > 0 && (
							<p className="text-sm text-pretty text-muted-foreground">
								{andList.format(gone.map((competency) => competency.name))}{" "}
								{gone.length === 1 ? "is" : "are"} no longer in this workspace. The practice is
								created without {gone.length === 1 ? "it" : "them"}.
							</p>
						)}
					</AlertRegion>
				</FieldGroup>
			</DialogBody>
			<DialogFooter>
				<DialogClose render={<Button type="button" variant="outline" disabled={pending} />}>
					Cancel
				</DialogClose>
				<Button pending={pending} type="submit" className="min-w-36" disabled={pending}>
					{pending ? "Creating…" : `Create ${kindName}`}
				</Button>
			</DialogFooter>
		</DialogForm>
	);
}
