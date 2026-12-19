import { type SubmitEvent, useState } from "react";

import type {
	PersonalAiModel,
	PersonalAiSettings,
	UpdatePersonalAiSettingsRequest,
} from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { definitionFor } from "@/components/common/status-def";
import { StatusBadge } from "@/components/common/StatusBadge";
import {
	DATA_HANDLING_DEFS,
	type DataHandlingTier,
	UNKNOWN_DATA_HANDLING_DEF,
} from "@/components/practice-vocabulary/data-handling-defs";
import { PERSONAL_MODEL_PROBLEM_DEFS } from "@/components/practice-vocabulary/personal-model-problem-defs";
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

export type PersonalAiSettingsState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			settings: PersonalAiSettings;
			pending: boolean;
			onSave: (body: UpdatePersonalAiSettingsRequest) => void;
	  };

export interface PersonalAiSettingsCardProps {
	state: PersonalAiSettingsState;
}

type AssignableTier = Exclude<DataHandlingTier, "UNDECLARED">;

const NO_MODEL = "none";
/** The server keeps budgets as NUMERIC(10,2). */
const BUDGET_LIMIT_USD = 100_000_000;

/**
 * The models and the two monthly budgets behind questions that people ask outside a workspace. The
 * form remounts on every saved answer, so it never shows a value the server did not keep.
 */
export function PersonalAiSettingsCard({ state }: PersonalAiSettingsCardProps) {
	return (
		<Card aria-busy={state.status === "loading" || undefined}>
			<CardHeader>
				<CardTitle>
					<h2>Questions outside a workspace</h2>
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
			{state.status === "ready" && (
				<PersonalAiSettingsForm key={savedKey(state.settings)} {...state} />
			)}
		</Card>
	);
}

function savedKey(saved: PersonalAiSettings): string {
	return [
		saved.inHouseModelId,
		saved.cloudModelId,
		saved.monthlyBudgetUsd,
		saved.personMonthlyBudgetUsd,
	].join("|");
}

function PersonalAiSettingsForm({
	settings: saved,
	pending,
	onSave,
}: Extract<PersonalAiSettingsState, { status: "ready" }>) {
	const [inHouseModelId, setInHouseModelId] = useState(saved.inHouseModelId);
	const [cloudModelId, setCloudModelId] = useState(saved.cloudModelId);
	const [monthlyBudgetUsd, setMonthlyBudgetUsd] = useState(saved.monthlyBudgetUsd);
	const [personMonthlyBudgetUsd, setPersonMonthlyBudgetUsd] = useState(
		saved.personMonthlyBudgetUsd,
	);

	const invalid =
		budgetError(monthlyBudgetUsd) !== null || budgetError(personMonthlyBudgetUsd) !== null;
	const dirty =
		inHouseModelId !== saved.inHouseModelId ||
		cloudModelId !== saved.cloudModelId ||
		monthlyBudgetUsd !== saved.monthlyBudgetUsd ||
		personMonthlyBudgetUsd !== saved.personMonthlyBudgetUsd;

	const handleSubmit = (event: SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		if (invalid || !dirty || pending) {
			return;
		}
		onSave({ inHouseModelId, cloudModelId, monthlyBudgetUsd, personMonthlyBudgetUsd });
	};

	return (
		<form
			aria-label="Questions outside a workspace"
			aria-busy={pending}
			className="contents"
			onSubmit={handleSubmit}
		>
			<CardContent className="flex flex-col gap-6">
				<p className="text-sm text-muted-foreground">{savedOutcome(saved)}</p>
				<FieldGroup>
					<ModelField
						tier="IN_HOUSE"
						description="Answers people who allow only in-house models."
						models={saved.models}
						savedId={saved.inHouseModelId}
						value={inHouseModelId}
						disabled={pending}
						onChange={setInHouseModelId}
					/>
					<ModelField
						tier="CLOUD"
						description="Answers people who also allow cloud models. Without it, they get the in-house model."
						models={saved.models}
						savedId={saved.cloudModelId}
						value={cloudModelId}
						disabled={pending}
						onChange={setCloudModelId}
					/>
					<BudgetField
						label="Monthly budget for everyone (USD)"
						description="What all these questions together may cost in one calendar month (UTC). 0 pauses them."
						value={monthlyBudgetUsd}
						disabled={pending}
						onChange={setMonthlyBudgetUsd}
					/>
					<BudgetField
						label="Monthly budget for each person (USD)"
						description="What one person may use of that budget in one calendar month (UTC). 0 pauses them."
						value={personMonthlyBudgetUsd}
						disabled={pending}
						onChange={setPersonMonthlyBudgetUsd}
					/>
				</FieldGroup>
			</CardContent>
			<CardFooter className="justify-end">
				<Button pending={pending} type="submit" disabled={invalid || !dirty || pending}>
					{pending ? "Saving…" : "Save settings"}
				</Button>
			</CardFooter>
		</form>
	);
}

function tierLabel(tier: AssignableTier): string {
	return definitionFor(DATA_HANDLING_DEFS, tier, UNKNOWN_DATA_HANDLING_DEF).label;
}

interface ModelFieldProps {
	tier: AssignableTier;
	description: string;
	models: PersonalAiModel[];
	savedId: number | undefined;
	value: number | undefined;
	disabled: boolean;
	onChange: (modelId: number | undefined) => void;
}

function ModelField({
	tier,
	description,
	models,
	savedId,
	value,
	disabled,
	onChange,
}: ModelFieldProps) {
	const label = `${tierLabel(tier)} model`;
	const chosen = models.find((model) => model.id === value);
	const items = [
		{ value: NO_MODEL, label: "No model" },
		// The saved model stays in the list when an edit in the catalog moved it to another tier.
		...models
			.filter((model) => model.tier === tier || model.id === savedId)
			.map((model) => ({
				value: String(model.id),
				label:
					model.problem === undefined
						? model.displayName
						: `${model.displayName} (${definitionFor(PERSONAL_MODEL_PROBLEM_DEFS, model.problem).label})`,
				// The server refuses a new choice that cannot answer, and keeps one that is already saved.
				disabled: model.id !== savedId && model.problem !== undefined,
			})),
	];

	return (
		<Field orientation="responsive">
			<FieldContent>
				<FieldLabel>{label}</FieldLabel>
				<FieldDescription>{description}</FieldDescription>
				{chosen !== undefined && <ChosenModelProblem model={chosen} tier={tier} />}
			</FieldContent>
			<Select
				items={items}
				value={value === undefined ? NO_MODEL : String(value)}
				disabled={disabled}
				onValueChange={(next) => onChange(next === NO_MODEL ? undefined : Number(next))}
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
	disabled: boolean;
	onChange: (valueUsd: number | undefined) => void;
}

function BudgetField({ label, description, value, disabled, onChange }: BudgetFieldProps) {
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
				disabled={disabled}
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
	return inHouse
		? "Set up for everyone who allows AI."
		: "Set up only for people who allow cloud models, because no in-house model can answer.";
}
