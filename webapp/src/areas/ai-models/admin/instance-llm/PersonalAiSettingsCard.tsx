import { AlertCircleIcon } from "lucide-react";
import { type SubmitEvent, useId, useState } from "react";

import type {
	PersonalAiModel,
	PersonalAiSettings,
	UpdatePersonalAiSettingsRequest,
} from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { definitionFor } from "@/components/common/status-def";
import { StatusBadge } from "@/components/common/StatusBadge";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import {
	DATA_HANDLING_DEFS,
	type DataHandlingTier,
	UNKNOWN_DATA_HANDLING_DEF,
} from "@/components/practice-vocabulary/data-handling-defs";
import { PERSONAL_MODEL_PROBLEM_DEFS } from "@/components/practice-vocabulary/personal-model-problem-defs";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
	Card,
	CardContent,
	CardDescription,
	CardFooter,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldError,
	FieldGroup,
	FieldLabel,
} from "@/components/ui/field";
import { NumberInput, NumberInputControl } from "@/components/ui/number-input";
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

export type PersonalAiSettingsState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			settings: PersonalAiSettings;
			pending: boolean;
			/** Set when the latest read failed, so `settings` are the last known ones. */
			refreshFailure?: RefreshFailure;
			/** Replaces the settings that carry `etag`, the ones that the admin's change started from. */
			onSave: (body: UpdatePersonalAiSettingsRequest, etag: string) => void;
	  };

export interface PersonalAiSettingsCardProps {
	state: PersonalAiSettingsState;
}

type AssignableTier = Exclude<DataHandlingTier, "UNDECLARED">;

const NO_MODEL = "none";
/** The server keeps budgets as NUMERIC(10,2). */
const BUDGET_LIMIT_USD = 100_000_000;

const EVERYONE_BUDGET = "Monthly budget for everyone (USD)";
const PERSON_BUDGET = "Monthly budget for each person (USD)";
const HEADING_ID = "personal-ai-settings-heading";

/** The models and the two monthly budgets behind questions that people ask outside a workspace. */
export function PersonalAiSettingsCard({ state }: PersonalAiSettingsCardProps) {
	return (
		<Card aria-busy={state.status === "loading" || undefined}>
			<CardHeader>
				<CardTitle>
					<h2 id={HEADING_ID} tabIndex={-1}>
						Questions outside a workspace
					</h2>
				</CardTitle>
				<CardDescription>
					The instance pays for these questions, and no workspace budget is used. They need a model
					and both budgets.
				</CardDescription>
			</CardHeader>
			{state.status === "loading" && (
				<CardContent className="flex flex-col gap-3">
					<Skeleton className="h-8 w-full" />
					<Skeleton className="h-8 w-full" />
					<Skeleton className="h-8 w-full" />
					<Skeleton className="h-8 w-full" />
				</CardContent>
			)}
			{state.status === "error" && (
				<CardContent>
					<QueryErrorAlert
						error={state.error}
						title="We could not load the settings for questions outside a workspace"
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				</CardContent>
			)}
			{state.status === "ready" && <PersonalAiSettingsForm {...state} />}
		</Card>
	);
}

/** The four values that a change replaces, as the form holds them. */
type Values = Omit<PersonalAiSettings, "models" | "etag">;

function valuesOf(settings: PersonalAiSettings): Values {
	return {
		inHouseModelId: settings.inHouseModelId,
		cloudModelId: settings.cloudModelId,
		monthlyBudgetUsd: settings.monthlyBudgetUsd,
		personMonthlyBudgetUsd: settings.personMonthlyBudgetUsd,
	};
}

function sameValues(one: Values, other: Values): boolean {
	return (
		one.inHouseModelId === other.inHouseModelId &&
		one.cloudModelId === other.cloudModelId &&
		one.monthlyBudgetUsd === other.monthlyBudgetUsd &&
		one.personMonthlyBudgetUsd === other.personMonthlyBudgetUsd
	);
}

/** The edit on top of newer saved settings: a value that the admin did not change follows what is saved. */
function rebased(draft: Values, base: Values, saved: Values): Values {
	return {
		inHouseModelId:
			draft.inHouseModelId === base.inHouseModelId ? saved.inHouseModelId : draft.inHouseModelId,
		cloudModelId:
			draft.cloudModelId === base.cloudModelId ? saved.cloudModelId : draft.cloudModelId,
		monthlyBudgetUsd:
			draft.monthlyBudgetUsd === base.monthlyBudgetUsd
				? saved.monthlyBudgetUsd
				: draft.monthlyBudgetUsd,
		personMonthlyBudgetUsd:
			draft.personMonthlyBudgetUsd === base.personMonthlyBudgetUsd
				? saved.personMonthlyBudgetUsd
				: draft.personMonthlyBudgetUsd,
	};
}

/**
 * One form for the life of the card, so focus stays on Save and an edit survives a later read. `base`
 * is the saved state that the edit started from. Another admin's change is a conflict only when it
 * meets an edit: an untouched form shows the new values.
 */
function PersonalAiSettingsForm({
	settings,
	pending,
	refreshFailure,
	onSave,
}: Extract<PersonalAiSettingsState, { status: "ready" }>) {
	const [base, setBase] = useState(settings);
	const [draft, setDraft] = useState(() => valuesOf(settings));
	const [sent, setSent] = useState<Values>();
	const keepFocusOnForm = useFocusOnLeave(HEADING_ID);
	const conflictId = useId();

	const saved = valuesOf(settings);
	const untouched = sameValues(draft, valuesOf(base));
	// An edit made while the save ran goes on from what that save stored.
	const ownChange = sameValues(draft, saved) || (sent !== undefined && sameValues(sent, saved));
	const conflict = settings.etag !== base.etag && !untouched && !ownChange;
	if (settings.etag !== base.etag && !conflict) {
		setBase(settings);
		setSent(undefined);
		if (untouched) {
			setDraft(saved);
		}
	}

	const invalid =
		budgetError(draft.monthlyBudgetUsd) !== null ||
		budgetError(draft.personMonthlyBudgetUsd) !== null ||
		gone(settings.models, draft.inHouseModelId) ||
		gone(settings.models, draft.cloudModelId);
	const canSave = !invalid && !conflict && !sameValues(draft, saved);
	const change = (values: Partial<Values>) => {
		setDraft((current) => ({ ...current, ...values }));
		// A save that failed must not make a later change elsewhere count as this admin's own.
		if (!pending) {
			setSent(undefined);
		}
	};

	const handleSubmit = (event: SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		if (!canSave || pending) {
			return;
		}
		setSent(draft);
		onSave(
			{
				inHouseModelId: draft.inHouseModelId ?? null,
				cloudModelId: draft.cloudModelId ?? null,
				monthlyBudgetUsd: draft.monthlyBudgetUsd ?? null,
				personMonthlyBudgetUsd: draft.personMonthlyBudgetUsd ?? null,
			},
			base.etag,
		);
	};

	return (
		<form
			aria-label="Questions outside a workspace"
			aria-busy={pending}
			className="contents"
			onSubmit={handleSubmit}
		>
			<CardContent className="flex flex-col gap-6">
				{refreshFailure !== undefined && (
					<QueryErrorAlert
						title="These settings may be out of date"
						retryRef={keepFocusOnForm}
						{...refreshFailure}
					/>
				)}
				<p className="text-sm text-muted-foreground">{savedOutcome(settings)}</p>
				<AlertRegion priority="assertive">
					{conflict && (
						<Alert variant="warning">
							<AlertCircleIcon />
							<AlertTitle id={conflictId}>These settings changed elsewhere</AlertTitle>
							<AlertDescription className="flex flex-col gap-2">
								<p>Your changes are not saved. These settings are saved now:</p>
								<SavedValues settings={settings} />
								<div className="flex flex-wrap gap-2">
									<Button
										ref={keepFocusOnForm}
										type="button"
										variant="outline"
										size="sm"
										onClick={() => {
											setBase(settings);
											setDraft(saved);
										}}
									>
										Discard my changes
									</Button>
									<Button
										ref={keepFocusOnForm}
										type="button"
										variant="outline"
										size="sm"
										onClick={() => {
											setBase(settings);
											setDraft(rebased(draft, valuesOf(base), saved));
										}}
									>
										Keep editing my changes
									</Button>
								</div>
							</AlertDescription>
						</Alert>
					)}
				</AlertRegion>
				<FieldGroup>
					<ModelField
						tier="IN_HOUSE"
						description="Answers people who allow only in-house models."
						models={settings.models}
						savedId={saved.inHouseModelId}
						value={draft.inHouseModelId}
						onChange={(inHouseModelId) => change({ inHouseModelId })}
					/>
					<ModelField
						tier="CLOUD"
						description="Answers people who also allow cloud models. Without it, they get the in-house model."
						models={settings.models}
						savedId={saved.cloudModelId}
						value={draft.cloudModelId}
						onChange={(cloudModelId) => change({ cloudModelId })}
					/>
					<BudgetField
						label={EVERYONE_BUDGET}
						description="What all these questions together may cost in one calendar month (UTC). 0 pauses them."
						value={draft.monthlyBudgetUsd}
						onChange={(monthlyBudgetUsd) => change({ monthlyBudgetUsd })}
					/>
					<BudgetField
						label={PERSON_BUDGET}
						description="What one person may use of that budget in one calendar month (UTC). 0 pauses them."
						value={draft.personMonthlyBudgetUsd}
						onChange={(personMonthlyBudgetUsd) => change({ personMonthlyBudgetUsd })}
					/>
				</FieldGroup>
			</CardContent>
			<CardFooter className="justify-end">
				{/* A saved form has nothing to save, and the reader who just pressed Save keeps the focus. */}
				<Button
					pending={pending}
					type="submit"
					disabled={!canSave}
					focusableWhenDisabled
					aria-describedby={conflict ? conflictId : undefined}
					className={canSave ? undefined : "opacity-50"}
				>
					{pending ? "Saving…" : "Save settings"}
				</Button>
			</CardFooter>
		</form>
	);
}

/** What another admin saved, beside the edit that this admin has not saved. */
function SavedValues({ settings }: { settings: PersonalAiSettings }) {
	const modelName = (id: number | undefined) =>
		settings.models.find((model) => model.id === id)?.displayName ?? "No model";
	const rows = [
		[modelLabel("IN_HOUSE"), modelName(settings.inHouseModelId)],
		[modelLabel("CLOUD"), modelName(settings.cloudModelId)],
		[EVERYONE_BUDGET, settings.monthlyBudgetUsd ?? "Not set"],
		[PERSON_BUDGET, settings.personMonthlyBudgetUsd ?? "Not set"],
	] as const;
	return (
		<dl>
			{rows.map(([label, value]) => (
				<div key={label} className="flex flex-wrap gap-x-2">
					<dt>{label}:</dt>
					<dd className="font-medium">{value}</dd>
				</div>
			))}
		</dl>
	);
}

function tierLabel(tier: AssignableTier): string {
	return definitionFor(DATA_HANDLING_DEFS, tier, UNKNOWN_DATA_HANDLING_DEF).label;
}

function modelLabel(tier: AssignableTier): string {
	return `${tierLabel(tier)} model`;
}

interface ModelFieldProps {
	tier: AssignableTier;
	description: string;
	models: PersonalAiModel[];
	savedId: number | undefined;
	value: number | undefined;
	onChange: (modelId: number | undefined) => void;
}

/** The admin chose a model that the list no longer holds: another admin deleted it, or it lost its tier. */
function gone(models: PersonalAiModel[], modelId: number | undefined): boolean {
	return modelId !== undefined && !models.some((model) => model.id === modelId);
}

const GONE_MODEL = "Model no longer available";

function ModelField({ tier, description, models, savedId, value, onChange }: ModelFieldProps) {
	const label = modelLabel(tier);
	const chosen = models.find((model) => model.id === value);
	const goneChoice = gone(models, value);
	const items = [
		{ value: NO_MODEL, label: "No model" },
		// The saved and the chosen model stay in the list when an edit in the catalog moved them to another tier.
		...models
			.filter((model) => model.tier === tier || model.id === savedId || model.id === value)
			.map((model) => ({
				value: String(model.id),
				label:
					model.problem === undefined
						? model.displayName
						: `${model.displayName} (${definitionFor(PERSONAL_MODEL_PROBLEM_DEFS, model.problem).label})`,
				// The server refuses a new choice that cannot answer, and keeps one that is already saved.
				disabled: model.id !== savedId && model.problem !== undefined,
			})),
		// Without an item of its own, the select would show the choice with no name.
		...(goneChoice ? [{ value: String(value), label: GONE_MODEL, disabled: true }] : []),
	];

	return (
		<Field orientation="responsive" invalid={goneChoice}>
			<FieldContent>
				<FieldLabel>{label}</FieldLabel>
				<FieldDescription>{description}</FieldDescription>
				{chosen !== undefined && <ChosenModelProblem model={chosen} tier={tier} />}
				{goneChoice && (
					<FieldError match>This model is no longer available here. Choose another one.</FieldError>
				)}
			</FieldContent>
			<Select
				items={items}
				value={value === undefined ? NO_MODEL : String(value)}
				onValueChange={(next) =>
					onChange(next === null || next === NO_MODEL ? undefined : Number(next))
				}
			>
				<SelectTrigger className="w-full @md/field-group:w-56">
					<SelectValue />
				</SelectTrigger>
				<SelectContent aria-label={label}>
					{items.map((item) => (
						<SelectItem
							key={item.value}
							value={item.value}
							disabled={"disabled" in item && item.disabled}
						>
							{item.label}
						</SelectItem>
					))}
				</SelectContent>
			</Select>
		</Field>
	);
}

function ChosenModelProblem({ model, tier }: { model: PersonalAiModel; tier: AssignableTier }) {
	if (model.tier !== tier) {
		const declared = definitionFor(DATA_HANDLING_DEFS, model.tier, UNKNOWN_DATA_HANDLING_DEF);
		return (
			<div className="flex flex-col gap-1">
				<StatusBadge def={declared} className="self-start" />
				<FieldDescription>
					This model is no longer declared as {tierLabel(tier)}, so it answers nothing here. Choose
					another one.
				</FieldDescription>
			</div>
		);
	}
	if (model.problem === undefined) {
		return null;
	}
	const def = definitionFor(PERSONAL_MODEL_PROBLEM_DEFS, model.problem);
	return (
		<div className="flex flex-col gap-1">
			<StatusBadge def={def} className="self-start" />
			<FieldDescription>{def.description}</FieldDescription>
		</div>
	);
}

interface BudgetFieldProps {
	label: string;
	description: string;
	value: number | undefined;
	onChange: (valueUsd: number | undefined) => void;
}

function BudgetField({ label, description, value, onChange }: BudgetFieldProps) {
	const error = budgetError(value);
	return (
		<Field orientation="responsive" invalid={error !== null}>
			<FieldContent>
				<FieldLabel>{label}</FieldLabel>
				<FieldDescription>{description}</FieldDescription>
				{error !== null && <FieldError match>{error}</FieldError>}
			</FieldContent>
			<NumberInput
				step={0.01}
				value={value ?? null}
				className="w-full @md/field-group:w-56"
				onValueChange={(next) => onChange(next ?? undefined)}
			>
				<NumberInputControl placeholder="Not set" />
			</NumberInput>
		</Field>
	);
}

/** An empty budget is valid: it turns these questions off. */
function budgetError(valueUsd: number | undefined): string | null {
	if (valueUsd === undefined) {
		return null;
	}
	if (valueUsd < 0) {
		return "Enter an amount of $0 or more.";
	}
	if (valueUsd >= BUDGET_LIMIT_USD) {
		return "Enter an amount below $100,000,000.";
	}
	return Number(valueUsd.toFixed(2)) === valueUsd
		? null
		: "Enter an amount with at most two decimal places.";
}

/** What the saved settings do now, so an unsaved edit never changes this sentence. */
function savedOutcome(saved: PersonalAiSettings): string {
	const answers = (modelId: number | undefined, tier: AssignableTier) =>
		saved.models.some(
			(model) => model.id === modelId && model.tier === tier && model.problem === undefined,
		);
	const inHouse = answers(saved.inHouseModelId, "IN_HOUSE");
	const cloud = answers(saved.cloudModelId, "CLOUD");
	if (saved.inHouseModelId === undefined && saved.cloudModelId === undefined) {
		return "Not set up: no model is chosen.";
	}
	if (!inHouse && !cloud) {
		return "Not set up: no chosen model can answer now.";
	}
	if (saved.monthlyBudgetUsd === undefined || saved.personMonthlyBudgetUsd === undefined) {
		return "Not set up: a budget is missing.";
	}
	if (saved.monthlyBudgetUsd === 0 || saved.personMonthlyBudgetUsd === 0) {
		return "Paused: a budget is 0.";
	}
	const reach = inHouse
		? "Setup is complete."
		: "Setup is complete only for people who allow cloud models, because no in-house model can answer.";
	return `${reach} People cannot ask these questions yet. Each person must also allow AI, and confirm in their settings that it may be used outside a workspace.`;
}
