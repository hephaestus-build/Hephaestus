import { useId, useState } from "react";
import type { LearningRef, LearningType } from "@/api/types.gen";

import { focusFormError } from "@/components/patterns/forms/form-error";
import { AlertRegion } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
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
} from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import { andList, hasText } from "@/lib/text";

import {
	learningKeyProblem,
	MAX_KEY_LENGTH,
	proposeLearningKey,
} from "@/modules/learning/entry/learning-key";
import { MAX_NAME_LENGTH } from "./entry-limits";
import { typeName, typeNoun } from "./entry-words";
import { EntryChoice } from "./EntryLinksDialog";
import { canHelpWith, helpsWithNothing } from "./what-helps";

export interface NewLearningEntry {
	type: LearningType;
	key: string;
	name: string;
	/** The keys of what it helps with. */
	helpsWith: string[];
}

export interface NewLearningEntryDialogProps {
	/** What the admin can create here. With more than one, the admin chooses. The first is chosen first. */
	types: readonly [LearningType, ...LearningType[]];
	open: boolean;
	/** Every entry there is, in every state. The server refuses a second entry with one of their keys. */
	entries: readonly LearningRef[];
	pending: boolean;
	onOpenChange: (open: boolean) => void;
	/**
	 * Answers whether the entry exists now. The route then opens its page, where the admin writes the
	 * text. A refused entry keeps the dialog open with what the admin typed.
	 */
	onCreate: (entry: NewLearningEntry) => Promise<boolean>;
	/** What happens after the dialog. */
	note?: string;
	/** Off where an entry is linked on the page of what it helps with. */
	choosesHelpsWith?: boolean;
}

/** What sets one type apart from the others, for the admin who chooses it. */
const TYPE_HINTS = {
	COMPETENCY: "A broad ability, such as testing your changes.",
	LEARNING_OUTCOME: "One exact thing that someone can do, such as writing a test that fails first.",
	ACTIVITY: "Something to try in real work.",
	PRACTICE: "How your team works. A Review can check work against it.",
	GUIDE: "Explains how to do something, step by step.",
	EXAMPLE: "Shows good work, and what to notice in it.",
	CASE: "Tells what happened in real work, and what came of it.",
} satisfies Record<LearningType, string>;

/**
 * The type, the name and the key of a new entry, and what it helps with. The entry starts as a draft
 * that members do not see.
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
				<NewEntryForm onOpenChange={onOpenChange} {...form} />
			</DialogContent>
		</Dialog>
	);
}

function NewEntryForm({
	types,
	entries,
	pending,
	onOpenChange,
	onCreate,
	note = "It starts as a draft that members do not see. You write its text on the next page.",
	choosesHelpsWith = true,
}: Omit<NewLearningEntryDialogProps, "open">) {
	const id = useId();
	const [type, setType] = useState(types[0]);
	const [name, setName] = useState("");
	// `null`: the key follows the name until the admin types one.
	const [typedKey, setTypedKey] = useState<string | null>(null);
	const [chosen, setChosen] = useState<readonly LearningRef[]>([]);
	// Another admin can delete a draft while the dialog is open. Its box goes with it.
	const isHere = ({ key }: LearningRef) => entries.some((entry) => entry.key === key);
	const gone = chosen.filter((entry) => !isHere(entry));
	const targets = entries.filter((entry) => canHelpWith(type, entry.type));
	// A choice stays when the type changes, and it counts only for a type that allows it.
	const helpsWith = chosen.filter((entry) => targets.some(({ key }) => key === entry.key));
	const [attempted, setAttempted] = useState(false);
	const noun = typeNoun(type);
	const key = typedKey ?? proposeLearningKey(name);
	const problems = {
		name: hasText(name) ? null : `Give the ${noun} a name.`,
		key: learningKeyProblem(key, new Set(entries.map((entry) => entry.key))),
	};
	const shown = attempted ? problems : { name: null, key: null };

	// The page of the new entry replaces the dialog, so there is no button to give the focus back to.
	const keepFocusOnPage = useFocusOnLeave("main-content");

	const create = async () => {
		const first = (["name", "key"] as const).find((field) => problems[field] !== null);
		if (first !== undefined) {
			setAttempted(true);
			focusFormError({ fieldId: `${id}-${first}`, message: problems[first] ?? "" });
			return;
		}
		const created = {
			type,
			key,
			name: name.trim(),
			helpsWith: helpsWith.map((entry) => entry.key),
		};
		if (await onCreate(created)) {
			onOpenChange(false);
		}
	};

	return (
		<DialogForm
			ref={keepFocusOnPage}
			onSubmit={(event) => {
				event.preventDefault();
				void create();
			}}
		>
			<DialogHeader>
				<DialogTitle>New {noun}</DialogTitle>
				<DialogDescription>{note}</DialogDescription>
			</DialogHeader>
			<DialogBody className="py-1">
				<FieldGroup>
					{types.length > 1 && (
						<FieldSet disabled={pending}>
							<FieldLegend variant="label">Type</FieldLegend>
							<RadioGroup value={type} onValueChange={setType}>
								{types.map((choice) => (
									<Field key={choice} orientation="horizontal">
										<RadioGroupItem id={`${id}-${choice}`} value={choice} />
										<FieldContent>
											<FieldLabel htmlFor={`${id}-${choice}`}>{typeName(choice)}</FieldLabel>
											<FieldDescription>{TYPE_HINTS[choice]}</FieldDescription>
										</FieldContent>
									</Field>
								))}
							</RadioGroup>
						</FieldSet>
					)}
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
					{choosesHelpsWith && !helpsWithNothing(type) && targets.length > 0 && (
						<Collapsible>
							<CollapsibleSummary>
								Helps with
								{helpsWith.length > 0 && ` (${helpsWith.length})`}
							</CollapsibleSummary>
							<CollapsibleContent className="space-y-3 pt-2">
								<p className="text-sm text-muted-foreground">
									Members find it on the page of each one that you choose. You can change this
									later.
								</p>
								<EntryChoice
									choices={targets}
									chosen={helpsWith.map((entry) => entry.key)}
									disabled={pending}
									onChange={(keys) =>
										setChosen([
											...chosen.filter(
												(entry) => !targets.some(({ key: other }) => other === entry.key),
											),
											...targets.filter((entry) => keys.includes(entry.key)),
										])
									}
								/>
							</CollapsibleContent>
						</Collapsible>
					)}
					<AlertRegion>
						{gone.length > 0 && (
							<p className="text-sm text-pretty text-muted-foreground">
								{andList.format(gone.map((entry) => entry.name))} {gone.length === 1 ? "is" : "are"}{" "}
								no longer in this workspace. The {noun} is created without{" "}
								{gone.length === 1 ? "it" : "them"}.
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
					{pending ? "Creating…" : `Create ${noun}`}
				</Button>
			</DialogFooter>
		</DialogForm>
	);
}
