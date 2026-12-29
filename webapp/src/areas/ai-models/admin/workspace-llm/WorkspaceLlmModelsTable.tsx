import { useState } from "react";

import type { LlmApiProtocol, WorkspaceLlmModel } from "@/api/types.gen";
import { LlmModelToolChoiceStatus } from "@/areas/ai-models/admin/llm/LlmModelToolChoiceStatus";
import { priceLabel } from "@/areas/ai-models/lib/llm-pricing";
import { ModelReadinessStatus } from "@/areas/ai-models/vocabulary/ModelReadinessStatus";
import { AiMark } from "@/components/icons/AiMark";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { EditDeleteActions } from "@/components/patterns/forms/EditDeleteActions";
import { DataHandlingBadge } from "@/components/practice-vocabulary/DataHandlingBadge";
import {
	Table,
	TableBody,
	TableCaption,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";

export interface WorkspaceLlmModelsTableProps {
	providerName: string;
	/** The provider's API, which decides whether reviews can require a tool call at all. */
	apiProtocol: LlmApiProtocol;
	models: WorkspaceLlmModel[];
	/** Ids of the models with a write in flight. */
	mutatingIds: ReadonlySet<number>;
	onEdit: (model: WorkspaceLlmModel) => void;
	onDelete: (model: WorkspaceLlmModel) => void;
}

const COLUMNS = 5;

/** Compare models on one workspace provider. Check data handling and price before you edit a model. Deleting a model affects every assignment that uses it. */
export function WorkspaceLlmModelsTable({
	providerName,
	apiProtocol,
	models,
	mutatingIds,
	onEdit,
	onDelete,
}: WorkspaceLlmModelsTableProps) {
	const [deleting, setDeleting] = useState<WorkspaceLlmModel | null>(null);

	return (
		<>
			<Table bordered stacked className="min-w-200 table-fixed">
				<TableCaption className="sr-only">Models on {providerName}</TableCaption>
				<TableHeader>
					<TableRow variant="static">
						<TableHead scope="col">Model</TableHead>
						<TableHead scope="col" className="w-36">
							Data handling
						</TableHead>
						<TableHead scope="col" className="w-72">
							Price
						</TableHead>
						<TableHead scope="col" className="w-36">
							Status
						</TableHead>
						<TableHead scope="col" className="w-24 text-end">
							Actions
						</TableHead>
					</TableRow>
				</TableHeader>
				<TableBody>
					{models.length === 0 && (
						<TableRow variant="static">
							{/* Start-aligned: centred in a table wider than a phone, it would sit partly out of view. */}
							<TableCell colSpan={COLUMNS} className="h-16 whitespace-normal text-muted-foreground">
								This provider has no models yet.
							</TableCell>
						</TableRow>
					)}
					{models.map((model) => {
						const busy = mutatingIds.has(model.id);
						return (
							<TableRow key={model.id}>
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
								<TableCell label="Data handling">
									<DataHandlingBadge tier={model.dataHandlingTier} />
								</TableCell>
								{/* Left-aligned: `priceLabel` is a sentence, not a figure; `tabular-nums` only
								    aligns the digits inside it. It wraps inside its fixed column. */}
								<TableCell label="Price" className="whitespace-normal tabular-nums">
									{priceLabel(model, "workspace")}
								</TableCell>
								<TableCell label="Status">
									<div className="flex flex-col items-start gap-1">
										<ModelReadinessStatus readiness={model.readiness} />
										<LlmModelToolChoiceStatus
											apiProtocol={apiProtocol}
											forcedToolChoice={model.forcedToolChoice}
										/>
									</div>
								</TableCell>
								<TableCell actions>
									<EditDeleteActions
										name={model.displayName}
										disabled={busy}
										onEdit={() => onEdit(model)}
										onDelete={() => setDeleting(model)}
									/>
								</TableCell>
							</TableRow>
						);
					})}
				</TableBody>
			</Table>

			<ConfirmDialog
				subject={deleting}
				onClose={() => setDeleting(null)}
				title={(model) => `Delete “${model.displayName}”?`}
				description="Practice reviews and conversations stop using this model wherever you assigned it, until you assign another. You cannot undo this."
				confirmLabel="Delete model"
				onConfirm={onDelete}
			/>
		</>
	);
}
