import { GitBranch } from "lucide-react";
import { useId, useState } from "react";
import { definitionFor } from "@/components/common/status-def";

import type {
	LlmModel,
	ProductFeedbackDestinations,
	UpdateProductFeedbackDestinations,
} from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { RelativeTime } from "@/components/common/RelativeTime";
import { StatusBadge } from "@/components/common/StatusBadge";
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
	SelectItem,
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
					<GitBranch className="size-4 text-muted-foreground" aria-hidden />
					<h2>Destinations</h2>
				</CardTitle>
				<CardDescription>
					With a repository set, Hephaestus drafts an issue from each report and files it on GitHub.
					With none, reports stay saved in the admin console.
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
						description="Reports that people allow to be public become issues here."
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
						description="Reports that stay private become issues here. Saving removes this repository from every workspace, with its issues, Activity and the text of its work items. The data stays on GitHub. Until removal finishes, workspace members can still see copies. After you rename or transfer it, enter its new name here, so that reports can reach it. A repository you replace can be monitored again."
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
									Private reports then go to the repository that has this name now. A workspace can
									monitor your earlier repository again, with the reports in it.
								</FieldDescription>
							</FieldContent>
						</Field>
					)}
					<Field orientation="responsive">
						<FieldContent>
							<FieldLabel>Model</FieldLabel>
							<FieldDescription>
								Drafts each issue. Without a model, every report stays private and is filed as it
								was written, with the details Hephaestus finds removed.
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
							<SelectContent aria-label="Model">
								{modelItems.map((item) => (
									<SelectItem key={item.value} value={item.value}>
										{item.label}
									</SelectItem>
								))}
							</SelectContent>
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
								While paused, new and unfiled reports stay saved in the admin console, not on
								GitHub.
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
		<section aria-label="Health" className="flex flex-col gap-2">
			<h3 className="text-sm font-medium">Health</h3>
			<dl className="grid gap-x-6 gap-y-2 text-sm sm:grid-cols-2">
				<div>
					<dt className="text-muted-foreground">Drafts today</dt>
					<dd className="tabular-nums">
						{saved.draftsToday} of {saved.dailyDraftLimit}
					</dd>
				</div>
				<div>
					<dt className="text-muted-foreground">Last filing</dt>
					<dd>
						<RelativeTime value={saved.lastFiledAt} fallback="None yet" />
					</dd>
				</div>
				<div>
					<dt className="text-muted-foreground">Oldest waiting</dt>
					<dd>
						<RelativeTime value={saved.oldestWaitingSince} fallback="Nothing waits" />
					</dd>
				</div>
				<div>
					<dt className="text-muted-foreground">Figures from</dt>
					<dd>
						<RelativeTime value={saved.snapshotAt} fallback="Not counted yet" />
					</dd>
				</div>
			</dl>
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
