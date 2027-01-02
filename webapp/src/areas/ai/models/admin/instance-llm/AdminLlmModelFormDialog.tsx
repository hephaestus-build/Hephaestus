import { useState } from "react";
import {
	LlmModelCapabilities,
	type LlmModelCapabilitiesProps,
} from "@/areas/ai/models/admin/llm/LlmModelCapabilities";
import type { FieldErrors } from "@/areas/ai/models/forms/llm-form-fields";

import type { LlmModel, UpdateLlmModelSharingRequest } from "@/api/types.gen";
import type { AdminLlmModelSaveBody } from "@/areas/ai/models/forms/admin-llm-model-save";
import type { LlmModelFormField } from "@/areas/ai/models/forms/llm-form-validation";
import { FacetMultiSelect } from "@/components/patterns/results/FacetMultiSelect";
import { Button } from "@/components/ui/button";
import {
	Dialog,
	DialogBody,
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
	FieldLegend,
	FieldSeparator,
	FieldSet,
} from "@/components/ui/field";

import {
	modelCreateBodyOf,
	modelPriceBodyOf,
	modelUpdateBodyOf,
} from "@/areas/ai/models/admin/llm/llm-model-request";
import {
	LlmModelFields,
	type LlmModelFieldsValue,
	modelFieldsValueOf,
	validateModelFields,
} from "@/areas/ai/models/admin/llm/LlmModelFields";
import type { PriceModeValue } from "@/areas/ai/models/admin/llm/PriceModeEditor";
import { type ModelAccessScope, ModelAccessScopeChoice } from "./ModelAccessScopeChoice";
import { type WorkspaceOption, workspaceFacetOptions } from "./workspace-options";

export interface AdminLlmModelFormDialogProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	editing: LlmModel | null;
	workspaceOptions: WorkspaceOption[];
	probedModelIds: string[];
	pending: boolean;
	capabilities?: LlmModelCapabilitiesProps;
	onSave: (body: AdminLlmModelSaveBody) => void;
}

function priceValueOf(model: LlmModel | null): PriceModeValue {
	return {
		pricingMode: model?.currentPrice?.pricingMode ?? "UNPRICED",
		per1mInputUsd: model?.currentPrice?.per1mInputUsd,
		per1mOutputUsd: model?.currentPrice?.per1mOutputUsd,
		per1mCacheReadUsd: model?.currentPrice?.per1mCacheReadUsd,
		per1mCacheWriteUsd: model?.currentPrice?.per1mCacheWriteUsd,
		note: model?.currentPrice?.note,
	};
}

/** Creation includes initial access; a later access change goes through the dedicated dialog, which
 * states its immediate impact. */
export function AdminLlmModelFormDialog({
	open,
	onOpenChange,
	editing,
	...contentProps
}: AdminLlmModelFormDialogProps) {
	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			{open && (
				<AdminLlmModelFormDialogContent
					key={editing?.id ?? "new"}
					editing={editing}
					onOpenChange={onOpenChange}
					{...contentProps}
				/>
			)}
		</Dialog>
	);
}

type AdminLlmModelFormDialogContentProps = Omit<AdminLlmModelFormDialogProps, "open">;

function AdminLlmModelFormDialogContent({
	onOpenChange,
	editing,
	workspaceOptions,
	probedModelIds,
	pending,
	capabilities,
	onSave,
}: AdminLlmModelFormDialogContentProps) {
	const isEdit = editing !== null;
	const submitLabel = isEdit ? "Save changes" : "Add model";
	const [fields, setFields] = useState<LlmModelFieldsValue>(() =>
		modelFieldsValueOf(editing, priceValueOf(editing)),
	);
	const [accessScope, setAccessScope] = useState<ModelAccessScope>(
		editing?.visibility === "PUBLIC" ? "ALL" : "SELECTED",
	);
	const [sharedWorkspaceIds, setSharedWorkspaceIds] = useState<number[]>(
		editing?.grantedWorkspaceIds ?? [],
	);
	const [errors, setErrors] = useState<FieldErrors<LlmModelFormField>>({});

	const handleSubmit = (event: React.SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		const found = validateModelFields(fields, isEdit);
		setErrors(found);
		if (Object.keys(found).length > 0) {
			return;
		}

		const metadata = isEdit ? modelUpdateBodyOf(fields) : modelCreateBodyOf(fields);
		const priceBody = modelPriceBodyOf(fields.price);

		if (isEdit) {
			onSave({ metadata, price: priceBody });
			return;
		}
		const sharing: UpdateLlmModelSharingRequest =
			accessScope === "ALL"
				? { visibility: "PUBLIC" }
				: { visibility: "GRANTED", workspaceIds: sharedWorkspaceIds };
		onSave({ metadata, price: priceBody, sharing });
	};

	return (
		<DialogContent className="sm:max-w-lg">
			<DialogForm onSubmit={handleSubmit}>
				<DialogHeader>
					<DialogTitle>{isEdit ? "Edit model" : "Add model"}</DialogTitle>
					<DialogDescription>
						Name the model and specify how it handles data. People see this information when they
						choose a model.
					</DialogDescription>
				</DialogHeader>

				{/* This form outgrows a 320 px viewport; only the body scrolls, so the title and
				    "Add model" stay reachable. */}
				<DialogBody className="space-y-4 py-1">
					<LlmModelFields
						audience="instance"
						idPrefix="llm-model"
						isEdit={isEdit}
						wasEnabled={editing?.enabled ?? false}
						savedTier={editing?.dataHandlingTier}
						value={fields}
						onChange={setFields}
						errors={errors}
						upstreamIdSuggestions={probedModelIds}
						limits={editing?.limits}
					/>

					{!isEdit && (
						<FieldSet>
							<FieldLegend variant="label">Initial workspace access</FieldLegend>
							<ModelAccessScopeChoice
								idPrefix="llm-model-share"
								label="Initial workspace access"
								value={accessScope}
								onChange={setAccessScope}
							/>
							{accessScope === "SELECTED" && (
								<Field className="mt-3">
									<FacetMultiSelect
										variant="field"
										id="llm-model-share-workspaces"
										title="Workspaces"
										options={workspaceFacetOptions(workspaceOptions)}
										selected={sharedWorkspaceIds}
										onChange={setSharedWorkspaceIds}
										emptyLabel="No workspaces yet"
									/>
									{sharedWorkspaceIds.length === 0 && (
										<FieldDescription>
											No workspace has access yet. You can grant access from the models table.
										</FieldDescription>
									)}
								</Field>
							)}
						</FieldSet>
					)}
					{isEdit && capabilities && (
						<>
							<FieldSeparator />
							<LlmModelCapabilities {...capabilities} />
						</>
					)}
				</DialogBody>

				<DialogFooter>
					<Button type="button" variant="outline" onClick={() => onOpenChange(false)}>
						Cancel
					</Button>
					<Button pending={pending} type="submit">
						{pending ? "Saving…" : submitLabel}
					</Button>
				</DialogFooter>
			</DialogForm>
		</DialogContent>
	);
}
