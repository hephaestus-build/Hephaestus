import { Plus, ShieldCheck } from "lucide-react";
import { useState } from "react";

import type { LlmConnection, LlmModel } from "@/api/types.gen";
import { LlmModelToolChoiceStatus } from "@/areas/ai-models/admin/llm/LlmModelToolChoiceStatus";
import { priceFieldsOf, priceLabel } from "@/areas/ai-models/lib/llm-pricing";
import { ModelReadinessStatus } from "@/areas/ai-models/vocabulary/ModelReadinessStatus";
import { AiMark } from "@/components/icons/AiMark";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { EditDeleteActions } from "@/components/patterns/forms/EditDeleteActions";
import { DataHandlingBadge } from "@/components/practice-vocabulary/DataHandlingBadge";
import { Button } from "@/components/ui/button";
import {
	TableSkeleton,
	Table,
	TableBody,
	TableCaption,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { hasText } from "@/lib/text";

import { LlmConnectionApi } from "@/areas/ai-models/admin/llm/LlmConnectionApi";
import type { WorkspaceOption } from "./workspace-options";

export interface AdminLlmModelsSectionProps {
	connection: Pick<LlmConnection, "displayName" | "apiProtocol" | "purposes">;
	workspaceOptions: WorkspaceOption[];
	models: LlmModel[];
	/** The models have not been read yet; the table keeps its header and holds placeholder rows. */
	loading?: boolean;
	mutatingIds: ReadonlySet<number>;
	onAdd: () => void;
	/** A new model on this connection is being saved; Add waits for it, so it cannot be added twice. */
	addDisabled?: boolean;
	onEdit: (model: LlmModel) => void;
	onManageAccess: (model: LlmModel) => void;
	/** Opens the prices of the model that lack a cache rate, past ones included. */
	onCompleteCacheRates: (model: LlmModel) => void;
	onDelete: (model: LlmModel) => void;
}

const COLUMNS = 6;

/** Model, data handling, price, workspace access, status; the actions promise nothing. */
const SKELETON_COLUMNS = ["w-40", "w-24", "w-28", "w-24", "w-16", null];

function shareLabel(model: LlmModel, workspaces: WorkspaceOption[]): string {
	if (model.visibility === "PUBLIC") {
		return "All workspaces";
	}
	if (model.grantedWorkspaceIds.length === 0) {
		return "No workspaces";
	}
	const firstName = workspaces.find(
		(workspace) => workspace.id === model.grantedWorkspaceIds[0],
	)?.displayName;
	if (!hasText(firstName)) {
		return model.grantedWorkspaceIds.length === 1
			? "1 workspace"
			: `${model.grantedWorkspaceIds.length} workspaces`;
	}
	return model.grantedWorkspaceIds.length === 1
		? firstName
		: `${firstName} + ${model.grantedWorkspaceIds.length - 1} more`;
}

function cacheRatesLabel({ currentPrice }: LlmModel): string {
	const missing =
		currentPrice?.pricingMode === "PRICED" &&
		(currentPrice.per1mCacheReadUsd == null || currentPrice.per1mCacheWriteUsd == null);
	return missing ? "Cache rates missing" : "Cache rates";
}

/** Manage the models a connection offers to workspaces. Data handling describes where work goes. Status shows whether the model can run. */
export function AdminLlmModelsSection({
	connection,
	workspaceOptions,
	models,
	loading = false,
	mutatingIds,
	onAdd,
	addDisabled = false,
	onEdit,
	onManageAccess,
	onCompleteCacheRates,
	onDelete,
}: AdminLlmModelsSectionProps) {
	const [deleting, setDeleting] = useState<LlmModel | null>(null);
	const heading = `Models on ${connection.displayName}`;

	return (
		<div className="space-y-3">
			<div className="flex flex-wrap items-start justify-between gap-3">
				<div className="min-w-0 space-y-0.5">
					{/* `CardTitle` is a `<div>` and the caption a `<caption>`, so neither contributes to the
					    outline and an `h3` here would skip a level (WCAG SC 1.3.1) — despite the `text-sm`. */}
					<h2 className="text-sm font-medium wrap-anywhere">{heading}</h2>
					{/* The API decides which purposes these models can serve. */}
					<p className="text-sm text-muted-foreground">
						<LlmConnectionApi connection={connection} />
					</p>
				</div>
				<Button size="sm" variant="outline" disabled={addDisabled} onClick={onAdd}>
					<Plus className="size-4" aria-hidden />
					Add model
				</Button>
			</div>

			<Table bordered aria-busy={loading || undefined}>
				<TableCaption className="sr-only">{heading}</TableCaption>
				<TableHeader>
					<TableRow>
						<TableHead scope="col">Model</TableHead>
						<TableHead scope="col">Data handling</TableHead>
						<TableHead scope="col">Price</TableHead>
						<TableHead scope="col">Workspace access</TableHead>
						<TableHead scope="col">Status</TableHead>
						<TableHead scope="col" className="text-end">
							Actions
						</TableHead>
					</TableRow>
				</TableHeader>
				{loading ? (
					<TableSkeleton columns={SKELETON_COLUMNS} rows={3} />
				) : (
					<TableBody>
						{models.length === 0 && (
							<TableRow variant="static">
								<TableCell
									colSpan={COLUMNS}
									className="h-16 whitespace-normal text-muted-foreground"
								>
									No models yet. Add a model so workspaces can pick it.
								</TableCell>
							</TableRow>
						)}
						{models.map((model) => {
							const busy = mutatingIds.has(model.id);
							return (
								<TableRow key={model.id} id={`model-${model.id}`}>
									<TableHead
										scope="row"
										variant="body"
										className="max-w-64 min-w-36 align-middle wrap-anywhere"
									>
										<span className="flex min-w-0 items-center gap-2">
											<AiMark brand={model.brand} size="sm" />
											<span className="min-w-0 wrap-anywhere">{model.displayName}</span>
										</span>
									</TableHead>
									<TableCell>
										<DataHandlingBadge tier={model.dataHandlingTier} />
									</TableCell>
									{/* Left-aligned: `priceLabel` is a sentence, not a figure; `tabular-nums` only
								    aligns the digits inside it. */}
									<TableCell className="max-w-72 min-w-48 whitespace-normal tabular-nums">
										<div className="flex flex-col items-start gap-1">
											{priceLabel(priceFieldsOf(model), "instance")}
											<Button
												type="button"
												variant="link"
												size="inline"
												aria-label={`${cacheRatesLabel(model)} for ${model.displayName}`}
												disabled={busy}
												onClick={() => onCompleteCacheRates(model)}
											>
												{cacheRatesLabel(model)}
											</Button>
										</div>
									</TableCell>
									<TableCell className="max-w-56 wrap-anywhere whitespace-normal">
										{shareLabel(model, workspaceOptions)}
									</TableCell>
									<TableCell>
										<div className="flex flex-col items-start gap-1">
											<ModelReadinessStatus readiness={model.readiness} />
											<LlmModelToolChoiceStatus
												apiProtocol={connection.apiProtocol}
												forcedToolChoice={model.forcedToolChoice}
											/>
										</div>
									</TableCell>
									<TableCell className="text-end">
										<EditDeleteActions
											name={model.displayName}
											disabled={busy}
											onEdit={() => onEdit(model)}
											onDelete={() => setDeleting(model)}
										>
											<Button
												type="button"
												variant="outline"
												size="sm"
												aria-label={`Manage access for ${model.displayName}`}
												disabled={busy}
												onClick={() => onManageAccess(model)}
											>
												<ShieldCheck className="size-4" aria-hidden />
												Access
											</Button>
										</EditDeleteActions>
									</TableCell>
								</TableRow>
							);
						})}
					</TableBody>
				)}
			</Table>

			<ConfirmDialog
				subject={deleting}
				onClose={() => setDeleting(null)}
				title={(model) => `Delete “${model.displayName}”?`}
				description="You cannot delete a model while a workspace uses it or while it is selected for “Questions outside a workspace”. Deletion is permanent."
				confirmLabel="Delete model"
				onConfirm={onDelete}
			/>
		</div>
	);
}
