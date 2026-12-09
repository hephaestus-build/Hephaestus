import { type SubmitEvent, useId, useState } from "react";

import type { SupportResources } from "@/api/types.gen";
import { PlainTextWithLinks } from "@/components/common/PlainTextWithLinks";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";
import { Textarea } from "@/components/ui/textarea";

export type WorkspaceSupportResourcesState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| { status: "ready"; resources: SupportResources; pending: boolean };

export interface WorkspaceSupportResourcesSectionProps {
	state: WorkspaceSupportResourcesState;
	/** Null clears the workspace's own text, so the instance's applies again. */
	onSave: (text: string | null) => void;
}

/** The workspace's own support resources, which no screen shows to a member yet. */
export function WorkspaceSupportResourcesSection({
	state,
	onSave,
}: WorkspaceSupportResourcesSectionProps) {
	const id = useId();
	return (
		<section aria-labelledby={`${id}-heading`} className="space-y-3">
			<h2 id={`${id}-heading`} className="text-lg font-semibold">
				Support resources
			</h2>
			<p className="text-sm text-muted-foreground">
				Where members of this workspace find human help, such as a trusted contact or a counselling
				service. No screen shows this text to members yet. Leave it empty to use the text of the
				instance.
			</p>
			{state.status === "loading" && <Skeleton className="h-32 w-full" />}
			{state.status === "error" && (
				<QueryErrorAlert
					error={state.error}
					title="We could not load the support resources"
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && (
				<ResourcesForm
					// A save changes what applies: the form starts again from it.
					key={`${state.resources.source ?? "NONE"}:${state.resources.text ?? ""}`}
					resources={state.resources}
					pending={state.pending}
					onSave={onSave}
				/>
			)}
		</section>
	);
}

function ResourcesForm({
	resources,
	pending,
	onSave,
}: {
	resources: SupportResources;
	pending: boolean;
	onSave: (text: string | null) => void;
}) {
	const id = useId();
	const own = resources.source === "WORKSPACE" ? (resources.text ?? "") : "";
	const [text, setText] = useState(own);

	const submit = (event: SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		onSave(text.trim() === "" ? null : text);
	};

	return (
		<form onSubmit={submit} className="space-y-3">
			<Field>
				<FieldLabel>This workspace’s support resources</FieldLabel>
				<Textarea
					id={`${id}-text`}
					value={text}
					maxLength={4000}
					rows={4}
					onChange={(event) => setText(event.target.value)}
				/>
				<FieldDescription>Plain text. Web addresses become links.</FieldDescription>
			</Field>
			{resources.source === "INSTANCE" && resources.text !== undefined && (
				<div className="space-y-1 rounded-lg border p-3">
					<p className="text-sm font-medium">Members read the instance’s text now:</p>
					<PlainTextWithLinks text={resources.text} className="text-muted-foreground" />
				</div>
			)}
			{resources.source === undefined && (
				<p className="text-sm text-muted-foreground">
					Neither this workspace nor the instance has support resources yet.
				</p>
			)}
			<Button
				type="submit"
				pending={pending}
				data-agent-confirm="Saves the support resources of this workspace."
			>
				Save
			</Button>
		</form>
	);
}
