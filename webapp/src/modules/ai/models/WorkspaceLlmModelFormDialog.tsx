import { type ReactNode, useState } from "react";
import { FieldSeparator } from "@/components/ui/field";
import {
	LlmModelCapabilities,
	type LlmModelCapabilitiesProps,
} from "@/modules/ai/models/LlmModelCapabilities";
import type { FieldErrors } from "@/modules/ai/providers/llm-form-fields";

import type {
	CreateWorkspaceLlmModelRequest,
	UpdateWorkspaceLlmModelRequest,
	WorkspaceLlmModel,
} from "@/api/types.gen";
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
import {
	workspaceModelCreateBodyOf,
	workspaceModelUpdateBodyOf,
} from "@/modules/ai/models/llm-model-request";
import type { LlmModelFormField } from "@/modules/ai/models/llm-model-validation";
import {
	LlmModelFields,
	type LlmModelFieldsValue,
	modelFieldsValueOf,
	validateModelFields,
} from "@/modules/ai/models/LlmModelFields";
import type { PriceModeValue } from "@/modules/ai/models/PriceModeEditor";

export interface WorkspaceLlmModelFormDialogProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	editing: WorkspaceLlmModel | null;
	/** Shown above the fields, such as a failed refresh of the models the form edits. */
	notice?: ReactNode;
	pending: boolean;
	capabilities?: LlmModelCapabilitiesProps;
	onCreate: (body: CreateWorkspaceLlmModelRequest) => void;
	onUpdate: (id: number, body: UpdateWorkspaceLlmModelRequest) => void;
}

function priceValueOf(model: WorkspaceLlmModel | null): PriceModeValue {
	return {
		pricingMode: model?.pricingMode ?? "UNPRICED",
		per1mInputUsd: model?.per1mInputUsd,
		per1mOutputUsd: model?.per1mOutputUsd,
		per1mCacheReadUsd: model?.per1mCacheReadUsd,
		per1mCacheWriteUsd: model?.per1mCacheWriteUsd,
		note: model?.priceNote,
	};
}

/** Price is set inline: the workspace scope has no separate price endpoint, unlike the instance
 * catalog. */
export function WorkspaceLlmModelFormDialog({
	open,
	onOpenChange,
	editing,
	...contentProps
}: WorkspaceLlmModelFormDialogProps) {
	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			{open && (
				<WorkspaceLlmModelFormDialogContent
					key={editing?.id ?? "new"}
					editing={editing}
					{...contentProps}
				/>
			)}
		</Dialog>
	);
}

type WorkspaceLlmModelFormDialogContentProps = Omit<
	WorkspaceLlmModelFormDialogProps,
	"open" | "onOpenChange"
>;

function WorkspaceLlmModelFormDialogContent({
	editing,
	notice,
	pending,
	capabilities,
	onCreate,
	onUpdate,
}: WorkspaceLlmModelFormDialogContentProps) {
	const isEdit = editing !== null;
	const submitLabel = isEdit ? "Save changes" : "Add inactive model";
	const [fields, setFields] = useState<LlmModelFieldsValue>(() =>
		modelFieldsValueOf(editing, priceValueOf(editing)),
	);
	const [errors, setErrors] = useState<FieldErrors<LlmModelFormField>>({});

	const handleSubmit = (event: React.SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		const found = validateModelFields(fields, isEdit);
		setErrors(found);
		if (Object.keys(found).length > 0) {
			return;
		}

		if (isEdit) {
			onUpdate(editing.id, workspaceModelUpdateBodyOf(fields));
			return;
		}
		onCreate(workspaceModelCreateBodyOf(fields));
	};

	return (
		<DialogContent className="sm:max-w-lg">
			<DialogForm onSubmit={handleSubmit}>
				<DialogHeader>
					<DialogTitle>{isEdit ? "Edit model" : "Add model"}</DialogTitle>
					<DialogDescription>
						Name the model and declare how it handles data. Workspaces and developers see the
						declaration as a badge.
					</DialogDescription>
				</DialogHeader>

				{/* This form outgrows a 320 px viewport; without an internal scroll region the popup hangs
				    off both edges and neither the title nor the submit button can be reached. */}
				<DialogBody className="space-y-4 py-1">
					{notice}
					<LlmModelFields
						audience="workspace"
						idPrefix="wm"
						isEdit={isEdit}
						wasEnabled={editing?.enabled ?? false}
						savedTier={editing?.dataHandlingTier}
						value={fields}
						onChange={setFields}
						errors={errors}
						limits={editing?.limits}
					/>
					{isEdit && capabilities && (
						<>
							<FieldSeparator />
							<LlmModelCapabilities {...capabilities} />
						</>
					)}
				</DialogBody>

				<DialogFooter>
					<DialogClose render={<Button type="button" variant="outline" />}>Cancel</DialogClose>
					<Button pending={pending} type="submit">
						{pending ? "Saving…" : submitLabel}
					</Button>
				</DialogFooter>
			</DialogForm>
		</DialogContent>
	);
}
