import { useId, useState } from "react";
import { definitionFor } from "@/components/patterns/status/status-def";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { RepositoryIcon } from "@/integrations/github/scope";

import type {
	LlmModel,
	ProductFeedbackDestinations,
	UpdateProductFeedbackDestinations,
} from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import {
	Card,
	CardContent,
	CardDescription,
	CardFooter,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import { Checkbox } from "@/components/ui/checkbox";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldError,
	FieldGroup,
	FieldLabel,
} from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { NumberInput, NumberInputControl } from "@/components/ui/number-input";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";

import { REPOSITORY_CHECK_DEFS } from "./repository-check-defs";

/** An instance model that can draft issues, as the admin models page lists it. */
export type DraftingModel = Pick<LlmModel, "id" | "displayName" | "connectionDisplayName">;

export type AdminProductFeedbackDestinationsState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			destinations: ProductFeedbackDestinations;
			models: DraftingModel[];
			pending: boolean;
			onSave: (update: UpdateProductFeedbackDestinations) => void;
	  };

export interface AdminProductFeedbackDestinationsCardProps {
	state: AdminProductFeedbackDestinationsState;
}

/** The server's `UpdateProductFeedbackDestinationsDTO` rules. */
const REPOSITORY_PATTERN = /^[A-Za-z0-9_.-]+\/[A-Za-z0-9_.-]+$/u;
const DAILY_LIMIT_MAX = 1000;
const NO_MODEL = "none";

/**
 * Where the instance files product feedback, and whether it is working. The form remounts on every
 * saved answer, so it never shows a value the server did not keep.
 */
export function AdminProductFeedbackDestinationsCard({
	state,
}: AdminProductFeedbackDestinationsCardProps) {
	return (
		<Card>
			<CardHeader>
				<CardTitle className="flex items-center gap-2">
					<RepositoryIcon className="size-4 text-muted-foreground" aria-hidden />
					<h2>Destinations</h2>
				</CardTitle>
				<CardDescription>
					Choose where to file reports as GitHub issues. Without a repository, reports stay in the
					admin console.
				</CardDescription>
			</CardHeader>
			{state.status === "loading" && (
				<CardContent className="flex flex-col gap-3">
					<Skeleton className="h-8 w-full" />
					<Skeleton className="h-8 w-full" />
					<Skeleton className="h-8 w-2/3" />
				</CardContent>
			)}
			{state.status === "error" && (
				<CardContent>
					<QueryErrorAlert
						error={state.error}
						title="We could not load the product feedback destinations"
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				</CardContent>
			)}
			{state.status === "ready" && (
				<DestinationsForm key={savedKey(state.destinations)} {...state} />
			)}
		</Card>
	);
}

function savedKey(saved: ProductFeedbackDestinations): string {
	return [
		saved.publicRepository,
		saved.privateRepository,
		saved.llmModelId,
		saved.dailyDraftLimit,
		saved.paused,
		saved.noticeVersion,
	].join("|");
}

function DestinationsForm({
	destinations: saved,
	models,
	pending,
	onSave,
}: Extract<AdminProductFeedbackDestinationsState, { status: "ready" }>) {
	const id = useId();
	const [publicRepository, setPublicRepository] = useState(saved.publicRepository ?? "");
	const [privateRepository, setPrivateRepository] = useState(saved.privateRepository ?? "");
	const [model, setModel] = useState(
		saved.llmModelId === undefined ? NO_MODEL : String(saved.llmModelId),
	);
	const [limit, setLimit] = useState(String(saved.dailyDraftLimit));
	const [paused, setPaused] = useState(saved.paused);
	const [newNoticeVersion, setNewNoticeVersion] = useState(false);
	const [acceptAnother, setAcceptAnother] = useState(false);
	const nameTaken = saved.privateCheck === "ANOTHER_REPOSITORY";
	const anotherRepository = nameTaken && privateRepository.trim() === saved.privateRepository;
	// An answered tick must not stay for the next repository that takes the name.
	if (acceptAnother && !nameTaken) {
		setAcceptAnother(false);
	}

	const publicInvalid = !isRepository(publicRepository);
	const privateInvalid = !isRepository(privateRepository);
	const limitValue = Number(limit);
	const limitInvalid =
		limit.trim() === "" ||
		!Number.isInteger(limitValue) ||
		limitValue < 0 ||
		limitValue > DAILY_LIMIT_MAX;
	const modelItems = [
		{ value: NO_MODEL, label: "No model" },
		...models.map((option) => ({
			value: String(option.id),
			label: `${option.displayName} (${option.connectionDisplayName})`,
		})),
	];
	return (
		<form
			aria-label="Product feedback destinations"
			aria-busy={pending}
			onSubmit={(event) => {
				event.preventDefault();
				if (publicInvalid || privateInvalid || limitInvalid || pending) {
					return;
				}
				onSave({
					publicRepository: optional(publicRepository),
					privateRepository: optional(privateRepository),
					llmModelId: model === NO_MODEL ? undefined : Number(model),
					dailyDraftLimit: limitValue,
					paused,
					newNoticeVersion,
					acceptAnotherRepository: anotherRepository && acceptAnother,
				});
			}}
		>
			<CardContent className="flex flex-col gap-6">
				<FieldGroup>
					<RepositoryField
						id={`${id}-public`}
						label="Public repository"
						description="Only reports people agree to share publicly can become issues here."
						value={publicRepository}
						saved={saved.publicRepository}
						check={saved.publicCheck}
						invalid={publicInvalid}
						disabled={pending}
						onChange={setPublicRepository}
					/>
					<RepositoryField
						id={`${id}-private`}
						label="Private repository"
						description="Private reports go here. Saving removes this repository, its issues, Activity, and work item text from all workspaces. Members may see copies until removal finishes. GitHub keeps the data. Update this name after a transfer or rename. Workspaces can monitor a repository again once you replace it."
						value={privateRepository}
						saved={saved.privateRepository}
						check={saved.privateCheck}
						invalid={privateInvalid}
						disabled={pending}
						onChange={setPrivateRepository}
					/>
					{anotherRepository && (
						<Field orientation="horizontal">
							<Checkbox
								checked={acceptAnother}
								disabled={pending}
								onCheckedChange={setAcceptAnother}
							/>
							<FieldContent>
								<FieldLabel>Use this different repository</FieldLabel>
								<FieldDescription>
									Private reports will go to the repository that now uses this name. Workspaces can
									monitor the previous repository again, including its reports.
								</FieldDescription>
							</FieldContent>
						</Field>
					)}
					<Field orientation="responsive">
						<FieldContent>
							<FieldLabel>Model</FieldLabel>
							<FieldDescription>
								This model drafts GitHub issues. Without a model, all reports stay private.
								Hephaestus removes details it detects and files the remaining text as written.
							</FieldDescription>
						</FieldContent>
						<Select
							items={modelItems}
							value={model}
							disabled={pending}
							onValueChange={requireSelection(setModel)}
						>
							<SelectTrigger className="w-full @md/field-group:w-56">
								<SelectValue placeholder="Select a model" />
							</SelectTrigger>
							<SelectContent aria-label="Model" />
						</Select>
					</Field>
					<Field orientation="responsive" invalid={limitInvalid}>
						<FieldContent>
							<FieldLabel>Daily draft limit</FieldLabel>
							<FieldDescription>
								Drafts today: {saved.draftsToday} of {saved.dailyDraftLimit}. Over the limit,
								reports stay private and are filed without a draft.
							</FieldDescription>
							{limitInvalid && <FieldError match>Enter a whole number from 0 to 1000.</FieldError>}
						</FieldContent>
						<NumberInput
							step={1}
							value={limit === "" ? null : Number(limit)}
							onValueChange={(next) => setLimit(next === null ? "" : String(next))}
							disabled={pending}
							className="w-full @md/field-group:w-56"
						>
							<NumberInputControl inputMode="numeric" />
						</NumberInput>
					</Field>
					<Field orientation="horizontal">
						<FieldContent>
							<FieldLabel>Pause</FieldLabel>
							<FieldDescription>
								While paused, new and unfiled reports stay in the admin console.
							</FieldDescription>
						</FieldContent>
						<Switch
							id={`${id}-paused`}
							checked={paused}
							readOnly={pending}
							onCheckedChange={setPaused}
						/>
					</Field>
					<Field orientation="horizontal">
						<Checkbox
							checked={newNoticeVersion}
							disabled={pending}
							onCheckedChange={setNewNoticeVersion}
						/>
						<FieldContent>
							<FieldLabel>Ask everyone to choose again</FieldLabel>
							<FieldDescription>
								Raises the notice version from {saved.noticeVersion} to {saved.noticeVersion + 1}.
								Use this when your privacy notice names a new recipient or purpose.
							</FieldDescription>
						</FieldContent>
					</Field>
				</FieldGroup>
				<DestinationsHealth saved={saved} />
			</CardContent>
			<CardFooter className="justify-end">
				<Button
					pending={pending}
					type="submit"
					disabled={publicInvalid || privateInvalid || limitInvalid || pending}
				>
					{pending ? "Saving…" : "Save destinations"}
				</Button>
			</CardFooter>
		</form>
	);
}

interface RepositoryFieldProps {
	id: string;
	label: string;
	description: string;
	value: string;
	saved: string | undefined;
	check: ProductFeedbackDestinations["publicCheck"];
	invalid: boolean;
	disabled: boolean;
	onChange: (value: string) => void;
}

function RepositoryField({
	id,
	label,
	description,
	value,
	saved,
	check,
	invalid,
	disabled,
	onChange,
}: RepositoryFieldProps) {
	// The check describes the saved repository; a changed field is checked after the save.
	const changed = value.trim() !== (saved ?? "");
	const def = definitionFor(REPOSITORY_CHECK_DEFS, check);
	return (
		<Field orientation="responsive" invalid={invalid}>
			<FieldContent>
				<FieldLabel>{label}</FieldLabel>
				<FieldDescription>{description}</FieldDescription>
				{changed ? (
					<FieldDescription>Hephaestus checks it after you save.</FieldDescription>
				) : (
					saved !== undefined && (
						<div className="flex flex-col gap-1">
							<StatusBadge def={def} wrap className="self-start" />
							{check !== "INSTALLED" && <FieldDescription>{def.description}</FieldDescription>}
						</div>
					)
				)}
				{invalid && <FieldError match>Enter the repository as owner/name.</FieldError>}
			</FieldContent>
			<Input
				id={id}
				value={value}
				placeholder="owner/name"
				spellCheck={false}
				autoComplete="off"
				disabled={disabled}
				className="w-full @md/field-group:w-56"
				onChange={(event) => onChange(event.target.value)}
			/>
		</Field>
	);
}

function DestinationsHealth({ saved }: { saved: ProductFeedbackDestinations }) {
	return (
		<section aria-label="Health" className="flex flex-col gap-2 tabular-nums">
			<h3 className="text-sm font-medium">Health</h3>
			<DescriptionList variant="grid">
				<DescriptionListRow label="Drafts today">
					{saved.draftsToday} of {saved.dailyDraftLimit}
				</DescriptionListRow>
				<DescriptionListRow label="Last filing">
					<RelativeTime value={saved.lastFiledAt} fallback="None yet" />
				</DescriptionListRow>
				<DescriptionListRow label="Oldest waiting">
					<RelativeTime value={saved.oldestWaitingSince} fallback="Nothing waits" />
				</DescriptionListRow>
				<DescriptionListRow label="Figures from">
					<RelativeTime value={saved.snapshotAt} fallback="Not counted yet" />
				</DescriptionListRow>
			</DescriptionList>
		</section>
	);
}

function isRepository(value: string): boolean {
	const trimmed = value.trim();
	return trimmed === "" || REPOSITORY_PATTERN.test(trimmed);
}

function optional(value: string): string | undefined {
	const trimmed = value.trim();
	return trimmed === "" ? undefined : trimmed;
}
