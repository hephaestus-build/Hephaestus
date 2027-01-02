import { useState } from "react";

import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import {
	InputGroup,
	InputGroupAddon,
	InputGroupButton,
	InputGroupInput,
} from "@/components/ui/input-group";

export interface AddEntryFormProps {
	/** The tool's own noun: repository, project. */
	noun: string;
	/** A full name as the tool writes it, such as `octocat/hello-world`. */
	example: string;
	/** Resolves with why the entry was not added, or nothing when it was. */
	onAdd: (fullName: string) => Promise<string | undefined>;
}

/** Adds one entry to a connection by its full name. */
export function AddEntryForm({ noun, example, onAdd }: AddEntryFormProps) {
	const [name, setName] = useState("");
	const [pending, setPending] = useState(false);
	const [refusal, setRefusal] = useState<string>();
	const fullName = name.trim();
	const canSubmit = fullName.includes("/") && !pending;

	const submit = async () => {
		if (!canSubmit) {
			return;
		}
		setPending(true);
		setRefusal(undefined);
		const reason = await onAdd(fullName);
		setPending(false);
		setRefusal(reason);
		if (reason === undefined) {
			setName("");
		}
	};

	return (
		<form
			onSubmit={(event) => {
				event.preventDefault();
				void submit();
			}}
		>
			<Field invalid={refusal !== undefined}>
				<FieldLabel>Add a {noun}</FieldLabel>
				<InputGroup>
					<InputGroupInput
						value={name}
						onChange={(event) => setName(event.target.value)}
						readOnly={pending}
						autoComplete="off"
					/>
					<InputGroupAddon align="inline-end">
						<InputGroupButton type="submit" variant="outline" disabled={!canSubmit}>
							{pending ? "Adding…" : `Add ${noun}`}
						</InputGroupButton>
					</InputGroupAddon>
				</InputGroup>
				<FieldDescription>
					Enter the full name, for example <code>{example}</code>.
				</FieldDescription>
				{refusal !== undefined && <FieldError match>{refusal}</FieldError>}
			</Field>
		</form>
	);
}
