import { ChevronDown } from "lucide-react";
import { type ReactNode, type SubmitEvent, useId, useState } from "react";
import { flushSync } from "react-dom";
import { z } from "zod";
import type {
	RecentModelUsage,
	ModelAssignment,
	ModelAssignmentRequest,
	AvailableLlmModel,
} from "@/api/types.gen";
import { priceLabel } from "@/areas/ai-models/lib/llm-pricing";
import {
	BINDING_READINESS_DEFS,
	type BindingReadiness,
	bindingReadiness,
} from "@/areas/ai-models/vocabulary/binding-readiness-defs";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import {
	UNKNOWN_DATA_HANDLING_DEF,
	DATA_HANDLING_DEFS,
	type DataHandlingTier,
} from "@/components/practice-vocabulary/data-handling-defs";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import {
	Field,
	FieldDescription,
	FieldError,
	FieldGroup,
	FieldLabel,
	FieldLegend,
	FieldSet,
} from "@/components/ui/field";
import { NumberInput, NumberInputControl } from "@/components/ui/number-input";
import { Switch } from "@/components/ui/switch";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { formatCostUsd, formatRateUsd } from "@/lib/money";
import { hasText } from "@/lib/text";
import { estimateCost, usageFor } from "./model-activity";
import type { BindingTarget, BindingWrite } from "./ModelAssignmentsPage";
import { ModelPicker, type ModelSelection } from "./ModelPicker";

const MIN_TIMEOUT_SECONDS = 30;
const MAX_TIMEOUT_SECONDS = 10_800;

const CONVERSATION_TURN_SECONDS = 900;

/** The longest one attempt may last: a review attempt up to three hours, one Hephaestus answer 15 minutes. */
function timeoutCeiling(purpose: BindingTarget["purpose"]) {
	return purpose === "CONVERSATION"
		? {
				max: CONVERSATION_TURN_SECONDS,
				error: `Hephaestus stops an answer after 15 minutes, so enter ${CONVERSATION_TURN_SECONDS} seconds or less.`,
			}
		: {
				max: MAX_TIMEOUT_SECONDS,
				error: `One attempt of a review stops after three hours, so enter ${MAX_TIMEOUT_SECONDS} seconds or less.`,
			};
}

function bindingToSelection(binding?: ModelAssignment): ModelSelection | null {
	if (binding?.instanceModelId != null) {
		return { scope: "SHARED", id: binding.instanceModelId };
	}
	if (binding?.workspaceModelId != null) {
		return { scope: "WORKSPACE", id: binding.workspaceModelId };
	}
	return null;
}

export function modelOf(
	binding: ModelAssignment | undefined,
	models: AvailableLlmModel[],
): AvailableLlmModel | undefined {
	const selection = bindingToSelection(binding);
	return models.find((m) => m.scope === selection?.scope && m.id === selection.id);
}

const numberInput = (input: unknown) => (input === "" ? undefined : input);

const runLimitsSchema = (ceiling: ReturnType<typeof timeoutCeiling>) =>
	z.object({
		timeoutSeconds: z.preprocess(
			numberInput,
			z.coerce
				.number({ error: "Enter a number of seconds." })
				.int({ error: "Enter a whole number of seconds, 30 or more." })
				.min(MIN_TIMEOUT_SECONDS, { error: "Enter a whole number of seconds, 30 or more." })
				.max(ceiling.max, { error: ceiling.error }),
		),
	});

function limitErrors(limits: ReturnType<ReturnType<typeof runLimitsSchema>["safeParse"]>) {
	return limits.success ? undefined : z.flattenError(limits.error).fieldErrors;
}

// A refusal belongs to the rejected model; changing the model must clear that refusal.
function refusalOf(
	saveError: string | undefined,
	submitted: ModelSelection | null,
	selection: ModelSelection | null,
): string | undefined {
	const sameModel =
		submitted !== null &&
		selection !== null &&
		submitted.scope === selection.scope &&
		submitted.id === selection.id;
	return sameModel ? saveError : undefined;
}

interface ModelAssignmentEditorProps {
	recentUsage?: RecentModelUsage[];
	target: BindingTarget;
	binding?: ModelAssignment;
	availableModels: AvailableLlmModel[];
	ownProviderAllowed: boolean;
	practiceReviewsOff: boolean;
	pendingWrite?: BindingWrite;
	saveError?: string;
	onSave: (target: BindingTarget, body: ModelAssignmentRequest) => void;
	onTurnOff: (target: BindingTarget) => void;
}

export function ModelAssignmentEditor({
	recentUsage,
	target,
	binding,
	availableModels,
	ownProviderAllowed,
	practiceReviewsOff,
	pendingWrite,
	saveError,
	onSave,
	onTurnOff,
}: ModelAssignmentEditorProps) {
	const pending = pendingWrite !== undefined;
	const { purpose, tier } = target;
	const rowId = useId();
	const headingId = `${rowId}-heading`;
	const modelId = `${rowId}-model`;
	const timeoutId = `${rowId}-timeout`;

	const undeclared = tier === "UNDECLARED";
	const tierLabel = definitionFor(DATA_HANDLING_DEFS, tier, UNKNOWN_DATA_HANDLING_DEF).label;
	// The undeclared row takes any model; a declared row holds only models of its own tier.
	const pickerTier = undeclared ? undefined : tier;
	const noModels = !availableModels.some(
		(model) => pickerTier === undefined || model.dataHandlingTier === pickerTier,
	);
	const boundModel = modelOf(binding, availableModels);
	// A bound model whose facts were re-declared has dropped out of this row: the picker still names
	// it on the trigger, and the row says why it stopped serving.
	const boundModelMoved =
		boundModel !== undefined && pickerTier !== undefined && boundModel.dataHandlingTier !== tier;
	const hintShown = boundModelMoved || noModels;

	const [selection, setSelection] = useState<ModelSelection | null>(bindingToSelection(binding));
	const [submitted, setSubmitted] = useState<ModelSelection | null>(null);
	const refusal = refusalOf(saveError, submitted, selection);
	const [enabled, setEnabled] = useState(binding?.enabled ?? true);
	const ceiling = timeoutCeiling(purpose);
	const [timeoutSeconds, setTimeoutSeconds] = useState(() =>
		String(binding?.timeoutSeconds ?? ceiling.max),
	);
	const [showAdvanced, setShowAdvanced] = useState(false);
	const [showErrors, setShowErrors] = useState(false);
	const limits = runLimitsSchema(ceiling).safeParse({ timeoutSeconds });
	const fieldErrors = limitErrors(limits);
	const modelError = showErrors && !selection ? "Choose the model this runs on." : null;
	const timeoutError = showErrors ? fieldErrors?.timeoutSeconds?.[0] : undefined;

	const selected = availableModels.find(
		(model) => model.scope === selection?.scope && model.id === selection.id,
	);
	const changedModel = selected !== undefined && selected !== boundModel;
	const affected = binding?.servedTiers.map((served) =>
		served === "UNDECLARED"
			? "No choice yet"
			: definitionFor(DATA_HANDLING_DEFS, served, UNKNOWN_DATA_HANDLING_DEF).label,
	);
	const modelLabelId = `${rowId}-model-label`;

	const handleSubmit = (event: SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		if (!selection || !limits.success) {
			flushSync(() => {
				setShowErrors(true);
				if (!limits.success) {
					setShowAdvanced(true);
				}
			});
			event.currentTarget.reportValidity();
			return;
		}
		setSubmitted(selection);
		onSave(target, {
			instanceModelId: selection.scope === "SHARED" ? selection.id : undefined,
			workspaceModelId: selection.scope === "WORKSPACE" ? selection.id : undefined,
			timeoutSeconds: limits.data.timeoutSeconds,
			enabled,
		});
	};

	// Every row repeats the same controls, so each control names its row for a screen reader.
	const forRow = <span className="sr-only"> for {tierLabel}</span>;

	return (
		<div role="group" aria-labelledby={headingId} className="space-y-3 py-4 last:pb-0">
			<TierEditorHeading
				id={headingId}
				purpose={purpose}
				tier={tier}
				readiness={binding && !practiceReviewsOff ? bindingReadiness(binding) : null}
			/>
			<form onSubmit={handleSubmit} noValidate className="space-y-2">
				{/* Picker, switch and buttons on one line from `md`; the switch and buttons sit level
				    with the picker, below its label, whatever hint grows under it. */}
				<div className="grid items-start gap-x-6 gap-y-4 md:grid-cols-[minmax(0,32rem)_auto_1fr]">
					<Field invalid={Boolean(modelError ?? refusal)}>
						<FieldLabel id={modelLabelId}>Model{forRow}</FieldLabel>
						<ModelPicker
							required
							id={modelId}
							aria-labelledby={modelLabelId}
							availableModels={availableModels}
							tier={pickerTier}
							value={selection}
							onChange={setSelection}
							disabled={pending || noModels}
						/>
						{selected && !boundModelMoved && (
							<div className="space-y-1 text-sm text-muted-foreground" aria-live="polite">
								{changedModel && boundModel && enabled ? (
									<RateComparison current={boundModel} next={selected} rows={recentUsage ?? []} />
								) : (
									<>
										<p>{priceLabel(selected, "workspace")}</p>
										{selected.pricingMode === "PRICED" &&
											(selected.per1mCacheReadUsd != null ||
												selected.per1mCacheWriteUsd != null) && (
												<p>
													Cache reads {formatRateUsd(selected.per1mCacheReadUsd)} · Cache writes{" "}
													{formatRateUsd(selected.per1mCacheWriteUsd)} per 1M tokens
												</p>
											)}
									</>
								)}
								{(changedModel || !enabled) &&
									!practiceReviewsOff &&
									affected &&
									affected.length > 0 && (
										<p>Currently serves {new Intl.ListFormat("en").format(affected)}.</p>
									)}
							</div>
						)}
						{hintShown && (
							<ModelHint
								movedModel={boundModelMoved ? boundModel : undefined}
								noModels={noModels}
								undeclared={undeclared}
								tierLabel={tierLabel}
								ownProviderAllowed={ownProviderAllowed}
							/>
						)}
						{modelError && <FieldError match>{modelError}</FieldError>}
						{hasText(refusal) && <FieldError match>{refusal}</FieldError>}
					</Field>

					<Field orientation="horizontal" className="w-auto md:mt-7 md:h-8">
						<FieldLabel>Use this model{forRow}</FieldLabel>
						<Switch
							checked={selection != null && enabled}
							onCheckedChange={setEnabled}
							disabled={pending || selection == null}
						/>
					</Field>

					<RowActions
						bound={binding !== undefined}
						pendingWrite={pendingWrite}
						forRow={forRow}
						onClear={() => onTurnOff(target)}
					/>
				</div>

				<Collapsible open={showAdvanced} onOpenChange={setShowAdvanced}>
					<CollapsibleTrigger
						render={
							<Button type="button" variant="ghost" size="sm" className="group/adv -ml-2">
								Advanced{forRow}
								<ChevronDown
									className="transition-transform group-aria-expanded/adv:rotate-180"
									aria-hidden
								/>
							</Button>
						}
					/>
					<CollapsibleContent>
						<FieldSet className="pt-2 pb-2">
							<FieldLegend variant="label">Limits</FieldLegend>
							<FieldGroup>
								<Field invalid={Boolean(timeoutError)}>
									<FieldLabel>Timeout (seconds){forRow}</FieldLabel>
									<NumberInput
										value={timeoutSeconds === "" ? null : Number(timeoutSeconds)}
										onValueChange={(next) => setTimeoutSeconds(next === null ? "" : String(next))}
										disabled={pending}
									>
										<NumberInputControl
											id={timeoutId}
											inputMode="numeric"
											ref={(control) => control?.setCustomValidity(timeoutError ?? "")}
										/>
									</NumberInput>
									{hasText(timeoutError) && <FieldError match>{timeoutError}</FieldError>}
								</Field>
							</FieldGroup>
						</FieldSet>
					</CollapsibleContent>
				</Collapsible>
			</form>
		</div>
	);
}

interface TierEditorHeadingProps {
	id: string;
	purpose: BindingTarget["purpose"];
	tier: DataHandlingTier;
	readiness: BindingReadiness | null;
}

function TierEditorHeading({ id, purpose, tier, readiness }: TierEditorHeadingProps) {
	const { label, icon: TierIcon } = definitionFor(
		DATA_HANDLING_DEFS,
		tier,
		UNKNOWN_DATA_HANDLING_DEF,
	);
	return (
		<div className="flex flex-wrap items-start justify-between gap-x-4 gap-y-2">
			<div className="min-w-0 flex-1 space-y-0.5">
				<h4 id={id} className="flex items-center gap-2 text-sm font-medium">
					<TierIcon className="size-4 shrink-0 text-muted-foreground" aria-hidden="true" />
					{label}
				</h4>
				<p className="text-sm text-muted-foreground">{bindingAudience(purpose, tier, label)}</p>
			</div>
			{readiness && <StatusBadge def={BINDING_READINESS_DEFS[readiness]} />}
		</div>
	);
}

interface ModelHintProps {
	movedModel?: AvailableLlmModel;
	noModels: boolean;
	undeclared: boolean;
	tierLabel: string;
	/** False, only an instance admin can add a model, so the hint sends the admin to one. */
	ownProviderAllowed: boolean;
}

function ModelHint({
	movedModel,
	noModels,
	undeclared,
	tierLabel,
	ownProviderAllowed,
}: ModelHintProps) {
	if (movedModel) {
		return (
			<FieldDescription>
				{movedModel.displayName} is now declared as{" "}
				<span className="font-medium">
					{
						definitionFor(
							DATA_HANDLING_DEFS,
							movedModel.dataHandlingTier,
							UNKNOWN_DATA_HANDLING_DEF,
						).label
					}
				</span>{" "}
				and no longer serves this assignment.{" "}
				{noModels ? (
					<>
						Clear the assignment, or ask an instance admin for a model declared as{" "}
						<span className="font-medium">{tierLabel}</span>.
					</>
				) : (
					"Choose another model, or clear the assignment."
				)}
			</FieldDescription>
		);
	}
	if (undeclared) {
		return (
			<FieldDescription>
				No model for this use is available yet.{" "}
				{ownProviderAllowed
					? "Ask an instance admin to share one, or connect a provider under Your providers."
					: "Ask an instance admin to share one."}
			</FieldDescription>
		);
	}
	return (
		<FieldDescription>
			No model for this use declared as <span className="font-medium">{tierLabel}</span> is
			available yet.{" "}
			{ownProviderAllowed
				? "Ask an instance admin, or add one to a provider under Your providers."
				: "Ask an instance admin to share one."}
		</FieldDescription>
	);
}

interface RowActionsProps {
	bound: boolean;
	pendingWrite?: BindingWrite;
	forRow: ReactNode;
	onClear: () => void;
}

function RowActions({ bound, pendingWrite, forRow, onClear }: RowActionsProps) {
	const pending = pendingWrite !== undefined;
	return (
		<div className="flex flex-wrap items-center justify-end gap-2 md:mt-7 md:h-8">
			{bound && (
				<Button
					pending={pendingWrite === "CLEAR"}
					type="button"
					variant="outline"
					size="sm"
					onClick={onClear}
					disabled={pending}
				>
					{pendingWrite === "CLEAR" ? "Clearing…" : "Clear assignment"}
					{forRow}
				</Button>
			)}
			<Button pending={pendingWrite === "SAVE"} type="submit" size="sm" disabled={pending}>
				{pendingWrite === "SAVE" ? "Saving…" : "Save assignment"}
				{forRow}
			</Button>
		</div>
	);
}

function bindingAudience(
	purpose: BindingTarget["purpose"],
	tier: DataHandlingTier,
	tierLabel: string,
): string {
	if (purpose === "CONVERSATION") {
		return tier === "UNDECLARED"
			? "No member’s AI choice allows this assignment, so no conversation uses it."
			: `For members whose AI choice allows ${tierLabel}.`;
	}
	switch (tier) {
		case "IN_HOUSE": {
			return "Every review uses this one when it is ready.";
		}
		case "CLOUD": {
			return "Reviews use this one when no In-house assignment is ready. Members who chose In-house then get no review.";
		}
		case "UNDECLARED": {
			return "Reviews use this one when no In-house or Cloud assignment is ready. Members who chose In-house then get no review.";
		}
	}
}

function rate(model: AvailableLlmModel, value?: number) {
	if (model.pricingMode === "NO_CHARGE") {
		return "$0";
	}
	return value == null ? "—" : formatRateUsd(value);
}

function RateComparison({
	current,
	next,
	rows,
}: {
	current: AvailableLlmModel;
	next: AvailableLlmModel;
	rows: RecentModelUsage[];
}) {
	const usage = usageFor(current, rows);

	const candidate = usageFor(next, rows);
	return (
		<Table
			aria-label="Model comparison"
			className="table-fixed [&_td]:wrap-anywhere [&_td]:whitespace-normal [&_th]:wrap-anywhere [&_th]:whitespace-normal"
		>
			<TableHeader>
				<TableRow>
					<TableHead scope="col">Model</TableHead>
					<TableHead scope="col">Now</TableHead>
					<TableHead scope="col">After saving</TableHead>
				</TableRow>
			</TableHeader>
			<TableBody>
				{[
					["Name", current.displayName, next.displayName],
					[
						"Runs in",
						definitionFor(DATA_HANDLING_DEFS, current.dataHandlingTier, UNKNOWN_DATA_HANDLING_DEF)
							.label,
						definitionFor(DATA_HANDLING_DEFS, next.dataHandlingTier, UNKNOWN_DATA_HANDLING_DEF)
							.label,
					],
					["Input per 1M", rate(current, current.per1mInputUsd), rate(next, next.per1mInputUsd)],
					["Output per 1M", rate(current, current.per1mOutputUsd), rate(next, next.per1mOutputUsd)],
					[
						"Cache reads per 1M",
						rate(current, current.per1mCacheReadUsd),
						rate(next, next.per1mCacheReadUsd),
					],
					[
						"Cache writes per 1M",
						rate(current, current.per1mCacheWriteUsd),
						rate(next, next.per1mCacheWriteUsd),
					],
					[
						"Reasoning effort",
						current.reasoningEffort?.toLowerCase() ?? "—",
						next.reasoningEffort?.toLowerCase() ?? "—",
					],
				].map(([label, now, after]) => (
					<TableRow key={label} variant="static">
						<TableHead scope="row">{label}</TableHead>
						<TableCell>{now}</TableCell>
						<TableCell>{after}</TableCell>
					</TableRow>
				))}
				{usage && (
					<TableRow variant="static">
						<TableHead scope="row">Cost for the same tokens</TableHead>
						{[current, next].map((model) => {
							const amount = estimateCost(usage, model);
							return (
								<TableCell key={model.id + model.scope}>
									{amount == null ? "—" : formatCostUsd(amount)}
								</TableCell>
							);
						})}
					</TableRow>
				)}
				{rows.length > 0 && (
					<TableRow variant="static">
						<TableHead colSpan={3} scope="colgroup">
							Last 7 days across this workspace
						</TableHead>
					</TableRow>
				)}
				{rows.length > 0 &&
					[
						["Average time per call", usage?.time, candidate?.time],
						["Failed calls", usage?.failures, candidate?.failures],
						["AI spend", usage?.spend, candidate?.spend],
					].map(([label, before, after]) => (
						<TableRow key={label} variant="static">
							<TableHead scope="row">{label}</TableHead>
							<TableCell>{before ?? "—"}</TableCell>
							<TableCell>{after ?? "—"}</TableCell>
						</TableRow>
					))}
			</TableBody>
		</Table>
	);
}
