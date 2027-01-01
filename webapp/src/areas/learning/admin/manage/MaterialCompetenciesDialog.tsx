import { useId, useState } from "react";

import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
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
import { Field, FieldGroup, FieldLabel } from "@/components/ui/field";

import type { LearningRef, ManagedEntry } from "./learning-api";
import { LEARNING_STATE_DEFS } from "./learning-words";

/** A list as the admin saw it, and as it is to be. The server refuses the change when `from` is no longer true. */
export interface ListChange {
	from: string[];
	to: string[];
}

export interface MaterialCompetenciesDialogProps {
	/** The practice whose competencies the admin chooses. The parent keeps it while the dialog closes. */
	material: ManagedEntry | null;
	/** Every competency of the workspace, in the order of the workspace. */
	competencies: readonly LearningRef[];
	open: boolean;
	pending: boolean;
	onOpenChange: (open: boolean) => void;
	/** Answers whether the change is saved. A refused change keeps the dialog open with the choice. */
	onSubmit: (material: ManagedEntry, competencies: ListChange) => Promise<boolean>;
}

/**
 * The competencies that one practice stands under: any number, also none. One Save is one write, so a
 * move from one competency to another cannot stop half way.
 */
export function MaterialCompetenciesDialog({
	material,
	competencies,
	open,
	pending,
	onOpenChange,
	onSubmit,
}: MaterialCompetenciesDialogProps) {
	return (
		<Dialog
			open={open}
			onOpenChange={(next, details) => {
				// A save on its way owns the dialog until its answer: a refusal needs the choice.
				if (!next && pending) {
					details.cancel();
					return;
				}
				onOpenChange(next);
			}}
		>
			<DialogContent className="sm:max-w-md" showCloseButton={!pending}>
				{material !== null && (
					<CompetenciesForm
						key={material.key}
						material={material}
						competencies={competencies}
						pending={pending}
						onOpenChange={onOpenChange}
						onSubmit={onSubmit}
					/>
				)}
			</DialogContent>
		</Dialog>
	);
}

function CompetenciesForm({
	material,
	competencies,
	pending,
	onOpenChange,
	onSubmit,
}: Omit<MaterialCompetenciesDialogProps, "open" | "material"> & { material: ManagedEntry }) {
	const idPrefix = useId();
	const saved = material.competencies.map(({ key }) => key);
	const [chosen, setChosen] = useState(saved);
	const unchanged = chosen.length === saved.length && saved.every((key) => chosen.includes(key));

	const save = async () => {
		if (unchanged || (await onSubmit(material, { from: saved, to: chosen }))) {
			onOpenChange(false);
		}
	};

	return (
		<DialogForm
			onSubmit={(event) => {
				event.preventDefault();
				void save();
			}}
		>
			<DialogHeader>
				<DialogTitle>Competencies of {material.name}</DialogTitle>
				<DialogDescription>
					Members find it under each competency that you choose and that is in use. With none of
					these, it stands under Other.
				</DialogDescription>
			</DialogHeader>
			<DialogBody className="py-1">
				<FieldGroup className="gap-3">
					{competencies.map((competency) => {
						const id = `${idPrefix}-competency-${competency.key}`;
						return (
							<Field key={competency.key} orientation="horizontal">
								<Checkbox
									id={id}
									checked={chosen.includes(competency.key)}
									disabled={pending}
									onCheckedChange={(checked) =>
										setChosen(
											checked
												? [...chosen, competency.key]
												: chosen.filter((key) => key !== competency.key),
										)
									}
								/>
								<FieldLabel htmlFor={id} className="font-normal">
									{competency.name}
								</FieldLabel>
								{competency.state !== "ACTIVE" && (
									<StatusBadge def={definitionFor(LEARNING_STATE_DEFS, competency.state)} />
								)}
							</Field>
						);
					})}
				</FieldGroup>
			</DialogBody>
			<DialogFooter>
				<DialogClose render={<Button type="button" variant="outline" disabled={pending} />}>
					Cancel
				</DialogClose>
				<Button
					pending={pending}
					type="submit"
					className="min-w-20"
					disabled={pending}
					data-agent-confirm={`Sets the competencies that ${material.name} stands under.`}
				>
					{pending ? "Saving…" : "Save"}
				</Button>
			</DialogFooter>
		</DialogForm>
	);
}
