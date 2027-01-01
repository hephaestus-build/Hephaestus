import { useId, useState } from "react";
import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { fileKey } from "@/integrations/figma/selection";

interface Props {
	pending?: "authorize" | "confirm" | "revoke";
	error?: string;
	onStart: () => void;
	onConfirm: (key: string) => void;
	onRevoke: () => void;
}

export function FileAccess({ pending, error, onStart, onConfirm, onRevoke }: Props) {
	const id = useId();
	const [link, setLink] = useState("");
	const [submitted, setSubmitted] = useState(false);
	const key = fileKey(link);
	const invalid = submitted && key === undefined;
	return (
		<details className="space-y-3">
			<summary className="cursor-pointer text-sm font-medium">Open a restricted Figma file</summary>
			<p className="text-sm">
				Link your Figma account in Settings. Then authorize Hephaestus to check which files you can
				open. Authorizing again clears your previous confirmations.
			</p>
			<div className="flex flex-wrap gap-2">
				<Button
					size="sm"
					variant="outline"
					pending={pending === "authorize"}
					disabled={Boolean(pending)}
					onClick={onStart}
				>
					Authorize Figma
				</Button>
				<Button
					size="sm"
					variant="ghost"
					pending={pending === "revoke"}
					disabled={Boolean(pending)}
					onClick={onRevoke}
				>
					Remove my access and confirmations
				</Button>
			</div>
			<form
				className="grid justify-items-start gap-3"
				onSubmit={(event) => {
					event.preventDefault();
					setSubmitted(true);
					if (key !== undefined) {
						onConfirm(key);
					}
				}}
			>
				<Field data-invalid={invalid}>
					<FieldLabel htmlFor={id}>File link</FieldLabel>
					<Input
						id={id}
						value={link}
						maxLength={4096}
						aria-invalid={invalid}
						disabled={Boolean(pending)}
						onValueChange={(value) => {
							setLink(value);
							setSubmitted(false);
						}}
					/>
					<FieldDescription>
						Confirm each file for 15 minutes. Shared reviews cannot read restricted files.
					</FieldDescription>
					{invalid && <FieldError match>Paste a Figma design or FigJam board link.</FieldError>}
				</Field>
				<Button size="sm" type="submit" pending={pending === "confirm"} disabled={Boolean(pending)}>
					Confirm file access
				</Button>
			</form>
			{error !== undefined && (
				<p role="alert" className="text-sm text-destructive">
					{error}
				</p>
			)}
		</details>
	);
}
