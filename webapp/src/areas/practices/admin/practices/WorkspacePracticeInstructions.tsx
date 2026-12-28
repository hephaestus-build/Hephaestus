import { PencilIcon } from "lucide-react";
import { useId, useState } from "react";

import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";
import { Textarea } from "@/components/ui/textarea";

interface WorkspacePracticeInstructionsProps {
	instructions: string;
	pending: boolean;
	onSave: (instructions: string) => Promise<boolean>;
}

export function WorkspacePracticeInstructions({
	instructions,
	pending,
	onSave,
}: WorkspacePracticeInstructionsProps) {
	const [editing, setEditing] = useState(false);
	const [text, setText] = useState(instructions);
	const inputId = useId();
	return (
		<Section
			title="Instructions"
			actions={
				editing ? undefined : (
					<Button
						variant="outline"
						onClick={() => {
							setText(instructions);
							setEditing(true);
						}}
					>
						<PencilIcon aria-hidden />
						Edit instructions
					</Button>
				)
			}
		>
			{editing ? (
				<form
					className="flex flex-col items-start gap-3"
					onSubmit={(event) => {
						event.preventDefault();
						void onSave(text).then((saved) => {
							if (saved) {
								setEditing(false);
							}
						});
					}}
				>
					<Label htmlFor={inputId}>Instructions</Label>
					<Textarea
						id={inputId}
						value={text}
						onChange={(event) => setText(event.currentTarget.value)}
						rows={10}
						required
						maxLength={12_000}
					/>
					<div className="flex flex-wrap gap-2">
						<Button
							type="submit"
							pending={pending}
							disabled={text.trim() === "" || text === instructions}
						>
							{pending ? "Saving…" : "Save draft"}
						</Button>
						<Button variant="ghost" disabled={pending} onClick={() => setEditing(false)}>
							Cancel
						</Button>
					</div>
				</form>
			) : (
				<p className="max-w-prose text-sm wrap-anywhere whitespace-pre-wrap">{instructions}</p>
			)}
		</Section>
	);
}
