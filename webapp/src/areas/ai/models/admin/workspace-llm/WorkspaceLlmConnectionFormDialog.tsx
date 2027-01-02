import { AlertTriangle } from "lucide-react";
import { type ReactNode, useState } from "react";
import type { FieldErrors } from "@/areas/ai/models/forms/llm-form-fields";

import type {
	CreateWorkspaceLlmConnectionRequest,
	UpdateWorkspaceLlmConnectionRequest,
	WorkspaceLlmConnection,
} from "@/api/types.gen";
import {
	connectionCreateBodyOf,
	connectionUpdateBodyOf,
} from "@/areas/ai/models/admin/llm/llm-connection-request";
import {
	connectionFieldsValueOf,
	LlmConnectionFields,
	type LlmConnectionFieldsValue,
	validateConnectionFields,
} from "@/areas/ai/models/admin/llm/LlmConnectionFields";
import type { LlmConnectionFormField } from "@/areas/ai/models/forms/llm-connection-validation";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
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
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Switch } from "@/components/ui/switch";

export interface WorkspaceLlmConnectionFormDialogProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	editing: WorkspaceLlmConnection | null;
	/** Shown above the fields, such as a failed refresh of the providers the form edits. */
	notice?: ReactNode;
	pending: boolean;
	onCreate: (body: CreateWorkspaceLlmConnectionRequest) => void;
	onUpdate: (id: number, body: UpdateWorkspaceLlmConnectionRequest) => void;
}

export function WorkspaceLlmConnectionFormDialog({
	open,
	onOpenChange,
	editing,
	...contentProps
}: WorkspaceLlmConnectionFormDialogProps) {
	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			{open && (
				<WorkspaceLlmConnectionFormDialogContent
					key={editing?.id ?? "new"}
					editing={editing}
					{...contentProps}
				/>
			)}
		</Dialog>
	);
}

type WorkspaceLlmConnectionFormDialogContentProps = Omit<
	WorkspaceLlmConnectionFormDialogProps,
	"open" | "onOpenChange"
>;

function WorkspaceLlmConnectionFormDialogContent({
	editing,
	notice,
	pending,
	onCreate,
	onUpdate,
}: WorkspaceLlmConnectionFormDialogContentProps) {
	const isEdit = editing !== null;
	const submitLabel = isEdit ? "Save changes" : "Add provider";
	const [fields, setFields] = useState<LlmConnectionFieldsValue>(() =>
		connectionFieldsValueOf(editing),
	);
	const [enabled, setEnabled] = useState(editing?.enabled ?? false);
	const [errors, setErrors] = useState<FieldErrors<LlmConnectionFormField>>({});

	const handleSubmit = (event: React.SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		const found = validateConnectionFields(fields, isEdit);
		setErrors(found);
		if (Object.keys(found).length > 0) {
			return;
		}

		if (editing) {
			onUpdate(editing.id, { ...connectionUpdateBodyOf(fields, editing), enabled });
			return;
		}
		onCreate(connectionCreateBodyOf(fields));
	};

	return (
		<DialogContent className="sm:max-w-lg">
			<DialogForm onSubmit={handleSubmit}>
				<DialogHeader>
					<DialogTitle>{isEdit ? "Edit provider" : "Add provider"}</DialogTitle>
					<DialogDescription>
						Connect an AI endpoint. Add and price its models next.
					</DialogDescription>
				</DialogHeader>

				{/* This form outgrows a 320 px viewport, so the body scrolls and the submit stays on screen. */}
				<DialogBody className="space-y-4 py-1">
					{notice}
					<LlmConnectionFields
						value={fields}
						onChange={setFields}
						errors={errors}
						isEdit={isEdit}
						hasApiKey={Boolean(editing?.hasApiKey)}
						apiKeyLast4={editing?.apiKeyLast4}
					/>

					<Field orientation="horizontal">
						<FieldContent>
							<FieldLabel>Active</FieldLabel>
							<FieldDescription>
								{isEdit
									? "Turn off to stop new requests to this provider."
									: "Starts inactive. Turn it on after you add a priced model."}
							</FieldDescription>
						</FieldContent>
						<Switch checked={enabled} disabled={!isEdit} onCheckedChange={setEnabled} />
					</Field>
					<AlertRegion>
						{editing?.enabled === true && !enabled && (
							<Alert variant="warning">
								<AlertTriangle aria-hidden />
								<AlertTitle>All workspace models will stop immediately</AlertTitle>
								<AlertDescription>
									Practice reviews and conversations cannot run until you reactivate this provider
									or pick another model.
								</AlertDescription>
							</Alert>
						)}
					</AlertRegion>
				</DialogBody>
				<DialogFooter>
					<DialogClose render={<Button type="button" variant="outline" />}>Cancel</DialogClose>
					<Button
						pending={pending}
						type="submit"
						data-agent-confirm={
							isEdit
								? "Saves your changes to this AI provider."
								: "Adds this AI provider to this workspace."
						}
					>
						{pending ? "Saving…" : submitLabel}
					</Button>
				</DialogFooter>
			</DialogForm>
		</DialogContent>
	);
}
