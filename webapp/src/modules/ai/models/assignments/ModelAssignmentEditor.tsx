import { ChevronDown } from "lucide-react";
import { type ReactNode, type SubmitEvent, useId, useState } from "react";
import { flushSync } from "react-dom";
import { z } from "zod";
import type { ModelAssignment, ModelAssignmentRequest, AvailableLlmModel } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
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
	UNKNOWN_DATA_HANDLING_DEF,
	DATA_HANDLING_DEFS,
	type DataHandlingTier,
} from "@/domain/learning/data-handling-defs";
import { hasText } from "@/lib/text";
import {
	BINDING_READINESS_DEFS,
	type BindingReadiness,
	bindingReadiness,
} from "@/modules/ai/models/assignments/binding-readiness-defs";
import {
	MODEL_PURPOSE_DEFS,
	type ModelPurpose,
	UNKNOWN_MODEL_PURPOSE_DEF,
} from "@/modules/ai/models/assignments/model-purpose-defs";

import { ModelPicker, type ModelSelection } from "./ModelPicker";

export interface BindingTarget {
	purpose: ModelPurpose;
	tier: DataHandlingTier;
}

export type BindingWrite = "SAVE" | "CLEAR";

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
	submitted: ModelSelection | undefined,
	selection: ModelSelection | null,
): string | undefined {
	return submitted !== undefined && sameSelection(submitted, selection) ? saveError : undefined;
}

function sameSelection(a: ModelSelection | null, b: ModelSelection | null): boolean {
	return a?.scope === b?.scope && a?.id === b?.id;
}

/** One tier of a purpose: its saved assignment and what the route knows about its writes. */
export interface TierAssignment {
	tier: DataHandlingTier;
	binding?: ModelAssignment;
	/** Changes when a write of this tier lands. The fields then show what the server returned. */
	revision: number;
	pendingWrite?: BindingWrite;
	/** The server's refusal of the last save of this tier, worded by the route. */
	saveError?: string;
	/** The model of another tier that serves the members of this tier now, as a sentence. */
	serving?: ReactNode;
}

interface TierValues {
	selection: ModelSelection | null;
	enabled: boolean;
	timeoutSeconds: string;
}

/** What an admin changed in one tier and not yet saved, with the revision that it changed. */
interface TierDraft extends TierValues {
	revision: number;
}

function savedValues(binding: ModelAssignment | undefined, maxTimeout: number): TierValues {
	return {
		selection: bindingToSelection(binding),
		enabled: binding?.enabled ?? true,
		timeoutSeconds: String(binding?.timeoutSeconds ?? maxTimeout),
	};
}

function sameValues(a: TierValues, b: TierValues): boolean {
	return (
		sameSelection(a.selection, b.selection) &&
		a.enabled === b.enabled &&
		a.timeoutSeconds === b.timeoutSeconds
	);
}

interface ModelAssignmentEditorProps {
	purpose: ModelPurpose;
	tiers: readonly TierAssignment[];
	availableModels: AvailableLlmModel[];
	ownProviderAllowed: boolean;
	practiceReviewsOff: boolean;
	onSave: (target: BindingTarget, body: ModelAssignmentRequest) => void;
	onTurnOff: (target: BindingTarget) => void;
}

/**
 * The assignments of one purpose, a tier each, with one Save for all of them. Save sends only the
 * tiers that changed, each in its own request, because the server stores each tier on its own.
 */
export function ModelAssignmentEditor({
	purpose,
	tiers,
	availableModels,
	ownProviderAllowed,
	practiceReviewsOff,
	onSave,
	onTurnOff,
}: ModelAssignmentEditorProps) {
	const [drafts, setDrafts] = useState<Partial<Record<DataHandlingTier, TierDraft>>>({});
	const [submitted, setSubmitted] = useState<Partial<Record<DataHandlingTier, ModelSelection>>>({});
	const [showErrors, setShowErrors] = useState(false);
	const ceiling = timeoutCeiling(purpose);
	const { title } = definitionFor(MODEL_PURPOSE_DEFS, purpose, UNKNOWN_MODEL_PURPOSE_DEF);

	const rows = tiers.map((row) => {
		const saved = savedValues(row.binding, ceiling.max);
		const draft = drafts[row.tier];
		// A draft of an earlier revision describes an assignment that the server has replaced.
		const values = draft?.revision === row.revision ? draft : saved;
		// A tier without a model has nothing to save, whatever its other fields hold.
		const dirty = values.selection !== null && !sameValues(values, saved);
		const limits = runLimitsSchema(ceiling).safeParse({ timeoutSeconds: values.timeoutSeconds });
		return { ...row, saved, values, dirty, limits };
	});
	const dirtyRows = rows.filter((row) => row.dirty);
	const saving = tiers.some((row) => row.pendingWrite === "SAVE");
	// A tier that is being cleared must not be saved in the same moment.
	const canSave = dirtyRows.length > 0 && tiers.every((row) => row.pendingWrite === undefined);

	const handleSubmit = (event: SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		// The button stays focusable, so the browser itself does not stop a submit.
		if (!canSave) {
			return;
		}
		if (dirtyRows.some((row) => !row.limits.success)) {
			flushSync(() => setShowErrors(true));
			event.currentTarget.reportValidity();
			return;
		}
		setShowErrors(false);
		for (const { tier, values, limits } of dirtyRows) {
			const { selection } = values;
			if (selection === null || !limits.success) {
				continue;
			}
			setSubmitted((previous) => ({ ...previous, [tier]: selection }));
			onSave(
				{ purpose, tier },
				{
					instanceModelId: selection.scope === "SHARED" ? selection.id : undefined,
					workspaceModelId: selection.scope === "WORKSPACE" ? selection.id : undefined,
					timeoutSeconds: limits.data.timeoutSeconds,
					enabled: values.enabled,
				},
			);
		}
	};

	return (
		<form onSubmit={handleSubmit} noValidate>
			<div className="divide-y border-t">
				{rows.map(({ tier, binding, revision, saved, values, dirty, limits, ...row }) => (
					<TierFields
						key={tier}
						purpose={purpose}
						tier={tier}
						binding={binding}
						pendingWrite={row.pendingWrite}
						serving={row.serving}
						values={values}
						onChange={(next) => {
							const edited = { ...values, ...next };
							setDrafts((previous) => ({
								...previous,
								// Fields that are back at the saved values are no change: they follow the server again.
								[tier]: sameValues(edited, saved) ? undefined : { ...edited, revision },
							}));
						}}
						refusal={refusalOf(row.saveError, submitted[tier], values.selection)}
						timeoutError={
							showErrors && dirty ? limitErrors(limits)?.timeoutSeconds?.[0] : undefined
						}
						availableModels={availableModels}
						ownProviderAllowed={ownProviderAllowed}
						practiceReviewsOff={practiceReviewsOff}
						onClear={() => onTurnOff({ purpose, tier })}
					/>
				))}
			</div>
			<div className="flex justify-end border-t pt-4">
				{/* A form without a change has nothing to save. The reader who pressed Save keeps the focus. */}
				<Button pending={saving} type="submit" size="sm" disabled={!canSave} focusableWhenDisabled>
					{saving ? "Saving…" : "Save changes"}
					<span className="sr-only"> to {title}</span>
				</Button>
			</div>
		</form>
	);
}

interface TierFieldsProps extends Pick<
	TierAssignment,
	"tier" | "binding" | "pendingWrite" | "serving"
> {
	purpose: ModelPurpose;
	values: TierValues;
	onChange: (next: Partial<TierValues>) => void;
	refusal?: string;
	timeoutError?: string;
	availableModels: AvailableLlmModel[];
	ownProviderAllowed: boolean;
	practiceReviewsOff: boolean;
	onClear: () => void;
}

function TierFields({
	purpose,
	tier,
	binding,
	pendingWrite,
	serving,
	values,
	onChange,
	refusal,
	timeoutError,
	availableModels,
	ownProviderAllowed,
	practiceReviewsOff,
	onClear,
}: TierFieldsProps) {
	const pending = pendingWrite !== undefined;
	const rowId = useId();
	const headingId = `${rowId}-heading`;
	const modelId = `${rowId}-model`;
	const timeoutId = `${rowId}-timeout`;
	const modelLabelId = `${rowId}-model-label`;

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

	const { selection, enabled, timeoutSeconds } = values;
	const [showAdvanced, setShowAdvanced] = useState(false);

	// Every row repeats the same controls, so each control names its row for a screen reader.
	const forRow = <span className="sr-only"> for {tierLabel}</span>;

	return (
		<div role="group" aria-labelledby={headingId} className="space-y-3 py-4">
			<TierEditorHeading
				id={headingId}
				purpose={purpose}
				tier={tier}
				serving={serving}
				readiness={binding && !practiceReviewsOff ? bindingReadiness(binding) : null}
			/>
			<div className="space-y-2">
				{/* Picker, switch and button on one line from `md`; the switch and button sit level
				    with the picker, below its label, whatever hint grows under it. */}
				<div className="grid items-start gap-x-6 gap-y-4 md:grid-cols-[minmax(0,32rem)_auto_1fr]">
					<Field invalid={hasText(refusal)}>
						<FieldLabel id={modelLabelId}>Model{forRow}</FieldLabel>
						<ModelPicker
							required
							id={modelId}
							aria-labelledby={modelLabelId}
							availableModels={availableModels}
							tier={pickerTier}
							value={selection}
							onChange={(next) => onChange({ selection: next })}
							disabled={pending || noModels}
						/>
						{hintShown && (
							<ModelHint
								movedModel={boundModelMoved ? boundModel : undefined}
								noModels={noModels}
								undeclared={undeclared}
								tierLabel={tierLabel}
								ownProviderAllowed={ownProviderAllowed}
							/>
						)}
						{hasText(refusal) && <FieldError match>{refusal}</FieldError>}
					</Field>

					<Field orientation="horizontal" className="w-auto md:mt-7 md:h-8">
						<FieldLabel>Use this model{forRow}</FieldLabel>
						<Switch
							checked={selection != null && enabled}
							onCheckedChange={(next) => onChange({ enabled: next })}
							disabled={pending || selection == null}
						/>
					</Field>

					{binding !== undefined && (
						<div className="flex justify-end md:mt-7 md:h-8">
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
						</div>
					)}
				</div>

				{/* An error in a closed panel could not take the focus, so the error keeps it open. */}
				<Collapsible open={showAdvanced || hasText(timeoutError)} onOpenChange={setShowAdvanced}>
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
								<Field invalid={hasText(timeoutError)}>
									<FieldLabel>Timeout (seconds){forRow}</FieldLabel>
									<NumberInput
										value={timeoutSeconds === "" ? null : Number(timeoutSeconds)}
										onValueChange={(next) =>
											onChange({ timeoutSeconds: next === null ? "" : String(next) })
										}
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
			</div>
		</div>
	);
}

interface TierEditorHeadingProps {
	id: string;
	purpose: BindingTarget["purpose"];
	tier: DataHandlingTier;
	serving?: ReactNode;
	readiness: BindingReadiness | null;
}

function TierEditorHeading({ id, purpose, tier, serving, readiness }: TierEditorHeadingProps) {
	const { label, icon: TierIcon } = definitionFor(
		DATA_HANDLING_DEFS,
		tier,
		UNKNOWN_DATA_HANDLING_DEF,
	);
	return (
		<div className="flex flex-wrap items-start justify-between gap-x-4 gap-y-2">
			<div className="min-w-0 flex-1 space-y-0.5">
				<h4 id={id} className="flex items-center gap-2 text-sm font-medium">
					<TierIcon className="size-4 shrink-0 text-muted-foreground" aria-hidden />
					{label}
				</h4>
				<p className="text-sm text-muted-foreground">{bindingAudience(purpose, tier)}</p>
				{serving !== undefined && <p className="text-sm text-muted-foreground">{serving}</p>}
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

function bindingAudience(purpose: BindingTarget["purpose"], tier: DataHandlingTier): string {
	if (purpose === "CONVERSATION") {
		if (tier === "UNDECLARED") {
			return "No member’s AI choice allows this assignment, so no conversation uses it.";
		}
		return tier === "IN_HOUSE"
			? "For members who chose In-house. Members who chose Cloud get it while no Cloud assignment is ready."
			: "For members who chose Cloud.";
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
