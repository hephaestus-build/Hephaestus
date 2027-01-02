import { AlertCircle, ChevronDownIcon } from "lucide-react";
import { useId, useState } from "react";
import type {
	ItemRef,
	PracticeReviewScopePreview,
	ReviewSettings,
	WorkspaceReviewScope,
} from "@/api/types.gen";
import { useUnsavedChanges } from "@/components/patterns/forms/use-unsaved-changes";
import { FacetMultiSelect, type FacetOption } from "@/components/patterns/results/FacetMultiSelect";
import { RemovableToken } from "@/components/patterns/results/RemovableToken";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import { Field, FieldDescription, FieldError, FieldLabel, FieldTitle } from "@/components/ui/field";
import {
	InputGroup,
	InputGroupAddon,
	InputGroupButton,
	InputGroupInput,
} from "@/components/ui/input-group";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemTitle,
} from "@/components/ui/item";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { guidanceFor } from "@/domain/integrations/guidance";
import { ItemReference, ItemScope } from "@/domain/items/ItemReference";
import { describeRef, referenceScope } from "@/domain/items/ladder";
import { isRemovedReference, isVisibleReference } from "@/domain/navigation/reference-visibility";
import { equalDraftValues } from "@/lib/equal-draft-values";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

type ScopeOptionState<TOption> =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| { status: "ready"; options: TOption[] };

/**
 * The repositories loaded so far. The directory is paged, so an item missing here may be on a page
 * not yet loaded; `more` says whether one is.
 */
export type RepositoryScopeOptions =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| { status: "ready"; options: ItemRef[]; total?: number; more?: MorePages };

/** Keep workspace IDs for settings even when a source can no longer be named. */
export function repositoryRows(items: readonly ItemRef[]) {
	const references = items.map((item) => item.reference);
	const scope = referenceScope(references);
	const rows = items.map(({ id, reference, removedAt }) => {
		const removed = removedAt != null || isRemovedReference(reference);
		const description = isVisibleReference(reference)
			? describeRef(reference, "named", scope)
			: undefined;
		return {
			id,
			reference,
			removed,
			name: description?.text ?? `Repository ${id}`,
			details: description?.extra,
		};
	});
	return { rows, references };
}

export type RepositoryRow = ReturnType<typeof repositoryRows>["rows"][number];

/** Members by account id. An unclaimed account is a member like any other. */
export type PeopleScopeOptions = ScopeOptionState<FacetOption>;

export interface WorkspacePracticeReviewScopeSettingsProps {
	settings: ReviewSettings;
	preview: (scope: WorkspaceReviewScope) => Promise<PracticeReviewScopePreview>;
	onSave: (scope: WorkspaceReviewScope, sourceEtag: string) => Promise<void>;
	repositories: RepositoryScopeOptions;
	people: PeopleScopeOptions;
}

type Workflow =
	| { status: "editing" }
	| { status: "checking" }
	| { status: "saving" }
	| { status: "error"; action: "preview" | "save" }
	| {
			status: "confirm";
			preview: PracticeReviewScopePreview;
			scope: WorkspaceReviewScope;
			sourceEtag: string;
	  };

export function WorkspacePracticeReviewScopeSettings({
	settings,
	preview,
	onSave,
	repositories,
	people,
}: WorkspacePracticeReviewScopeSettingsProps) {
	const repositoryScopeId = useId();
	const personScopeId = useId();
	const [storedDraft, setStoredDraft] = useState({
		baseScope: settings.reviewScope,
		baseEtag: settings.etag,
		scope: settings.reviewScope,
	});
	const storedDraftChanged = !equalDraftValues(storedDraft.scope, storedDraft.baseScope);
	const persistedScopeChanged = !equalDraftValues(storedDraft.baseScope, settings.reviewScope);
	const draft =
		persistedScopeChanged && !storedDraftChanged ? settings.reviewScope : storedDraft.scope;
	const setDraft = (scope: WorkspaceReviewScope) =>
		setStoredDraft((current) => {
			const hasUnmergedChanges =
				!equalDraftValues(current.scope, current.baseScope) &&
				!equalDraftValues(current.scope, settings.reviewScope);
			return {
				baseScope: hasUnmergedChanges ? current.baseScope : settings.reviewScope,
				baseEtag: hasUnmergedChanges ? current.baseEtag : settings.etag,
				scope,
			};
		});
	const [workflow, setWorkflow] = useState<Workflow>({ status: "editing" });
	const persisted = settings.reviewScope;
	const dirty = !equalDraftValues(draft, persisted);
	const conflicted = storedDraftChanged && persistedScopeChanged;
	const sourceEtag = persistedScopeChanged ? storedDraft.baseEtag : settings.etag;
	const busy = workflow.status === "checking" || workflow.status === "saving";
	const unsavedChanges = useUnsavedChanges({
		isDirty: dirty,
		disabled: busy,
		description: "Your review scope draft will be lost if you leave.",
	});

	const { rows, references } = repositoryRows(
		repositories.status === "ready" ? repositories.options : [],
	);
	const byItemId = new Map(rows.map((row) => [row.id, row]));
	// Every page loaded: an item missing from them is in no repository record of this workspace.
	const listComplete = repositories.status === "ready" && repositories.more?.hasMore !== true;
	const repositoryIds = draft.selectedRepositories.map((repository) => repository.repositoryItemId);
	const repositoryOptions = withPersistedOptions(
		repositories.status === "ready"
			? {
					status: "ready",
					options: rows.map(({ id, reference, name, details, removed }) => ({
						description: details,
						content: isVisibleReference(reference) ? (
							<>
								<ItemReference to={reference} level="named" interactive={false} />
								{removed && !isRemovedReference(reference) && " (removed)"}
							</>
						) : undefined,
						value: id,
						label: removed && !isRemovedReference(reference) ? `${name} (removed)` : name,
					})),
				}
			: repositories,
		repositoryIds,
		(id) => ({ value: id, label: `Repository ${id}` }),
		(id) => ({
			value: id,
			label: listComplete ? `Repository ${id} (source unavailable)` : `Repository ${id}`,
		}),
	);
	const personOptions = withPersistedOptions(
		people,
		draft.accountIds,
		(id) => ({ value: id, label: `Member ${id}` }),
		(id) => ({ value: id, label: `Member ${id} (unavailable)` }),
	);

	const personById = new Map(personOptions.map((option) => [option.value, option]));
	function selectedPerson(accountId: string) {
		const person = personById.get(accountId);
		if (!person) {
			return { label: `Member ${accountId}` };
		}
		const namesakes = personOptions.filter(
			(other) => other.value !== accountId && other.label === person.label,
		);
		const distinct =
			person.description !== undefined &&
			namesakes.every((other) => other.description !== person.description);
		if (namesakes.length > 0 && !distinct) {
			return { label: `${person.label} (Member ${accountId})` };
		}
		return {
			label:
				namesakes.length > 0 && person.description !== undefined
					? `${person.label} (${person.description})`
					: person.label,
			content:
				person.descriptionContent == null ? undefined : (
					<>
						{person.label} ({person.descriptionContent})
					</>
				),
		};
	}

	// A selection counts as selected whatever its repository's state: the server decides what of it
	// is reviewed, and the reader can see and remove every entry.
	const selectedRepositories =
		draft.repositories === "ALL"
			? settings.scopeSummary.monitoredRepositories
			: repositoryIds.length;
	const eligible = (id: string) =>
		people.status !== "ready" || people.options.some((option) => option.value === id);
	const selectedPeople =
		draft.people === "ALL"
			? settings.scopeSummary.eligiblePeople
			: draft.accountIds.filter(eligible).length;

	const save = async (scope: WorkspaceReviewScope, etag: string) => {
		setWorkflow({ status: "saving" });
		try {
			await onSave(scope, etag);
			setStoredDraft({ baseScope: scope, baseEtag: etag, scope });
			setWorkflow({ status: "editing" });
		} catch {
			setWorkflow({ status: "error", action: "save" });
		}
	};
	const review = async () => {
		if (conflicted) {
			return;
		}
		const scope = draft;
		const etag = sourceEtag;
		setWorkflow({ status: "checking" });
		try {
			const result = await preview(scope);
			if (result.widens) {
				setWorkflow({ status: "confirm", preview: result, scope, sourceEtag: etag });
			} else {
				await save(scope, etag);
			}
		} catch {
			setWorkflow({ status: "error", action: "preview" });
		}
	};

	let reviewButtonLabel = "Review changes";
	if (workflow.status === "checking") {
		reviewButtonLabel = "Checking impact…";
	} else if (workflow.status === "saving") {
		reviewButtonLabel = "Saving…";
	}

	return (
		<section className="space-y-6" aria-labelledby="review-scope-heading">
			{unsavedChanges.dialog}
			<div className="space-y-1">
				<h2 id="review-scope-heading" className="text-lg font-semibold">
					Review scope
				</h2>
				<p className="text-sm text-muted-foreground">
					Include the person linked to the work. That’s usually the author. For reviewer practices,
					it’s the reviewer. {guidanceFor("reviewScope")} About{" "}
					{settings.scopeSummary.recentReviewVolume} reviews started in this workspace during the
					last {settings.scopeSummary.estimateWindowDays} days.
				</p>
			</div>
			{conflicted ? (
				<Alert variant="warning" role="alert">
					<AlertCircle />
					<AlertTitle>Review scope changed elsewhere</AlertTitle>
					<AlertDescription>
						Your draft no longer matches the saved settings. Discard it to load the latest settings,
						then make your changes again.
						<Button
							variant="outline"
							size="sm"
							className="mt-2"
							onClick={() => {
								setStoredDraft({
									baseScope: settings.reviewScope,
									baseEtag: settings.etag,
									scope: settings.reviewScope,
								});
								setWorkflow({ status: "editing" });
							}}
						>
							Discard draft and load latest
						</Button>
					</AlertDescription>
				</Alert>
			) : null}

			<div className="flex flex-col gap-2">
				<ScopeLabel
					id={`${repositoryScopeId}-label`}
					label="Repositories"
					// A selection can hold repositories the workspace no longer monitors, so it is not a
					// share of the monitored ones.
					summary={`${String(selectedRepositories)} selected · ${String(settings.scopeSummary.monitoredRepositories)} monitored repositories`}
				/>
				<RadioGroup
					aria-labelledby={`${repositoryScopeId}-label`}
					value={draft.repositories}
					disabled={busy}
					onValueChange={(mode) => setDraft({ ...draft, repositories: mode })}
				>
					<label className="flex items-center gap-2" htmlFor={`${repositoryScopeId}-all`}>
						<RadioGroupItem id={`${repositoryScopeId}-all`} value="ALL" />
						All monitored repositories
					</label>
					<label className="flex items-center gap-2" htmlFor={`${repositoryScopeId}-selected`}>
						<RadioGroupItem id={`${repositoryScopeId}-selected`} value="SELECTED" />
						Selected repositories
					</label>
				</RadioGroup>
				{draft.repositories === "SELECTED" ? (
					<div className="space-y-3">
						{repositories.status === "error" ? (
							<QueryErrorAlert
								error={repositories.error}
								title="We could not load repositories"
								pending={repositories.pending}
								onRetry={repositories.onRetry}
							/>
						) : null}
						<ItemScope items={references}>
							<FacetMultiSelect
								id="scope-repositories"
								title="Choose repositories"
								variant="field"
								options={repositoryOptions}
								selected={repositoryIds}
								onChange={(ids) => {
									const byId = new Map(
										draft.selectedRepositories.map((repository) => [
											repository.repositoryItemId,
											repository,
										]),
									);
									setDraft({
										...draft,
										selectedRepositories: ids.map(
											(id) => byId.get(id) ?? { repositoryItemId: id, baseBranches: [] },
										),
									});
								}}
								disabled={busy || repositories.status !== "ready"}
								emptyLabel="No repositories"
							/>
						</ItemScope>
						{draft.selectedRepositories.length === 0 ? (
							<EmptySelection noun="repositories" allLabel="all monitored repositories" />
						) : (
							<ItemScope items={references}>
								<ItemGroup>
									{draft.selectedRepositories.map((repository) => (
										<RepositoryScopeRow
											key={repository.repositoryItemId}
											itemId={repository.repositoryItemId}
											row={byItemId.get(repository.repositoryItemId)}
											listComplete={listComplete}
											baseBranches={repository.baseBranches}
											disabled={busy}
											onChange={(baseBranches) =>
												setDraft({
													...draft,
													selectedRepositories: draft.selectedRepositories.map((entry) =>
														entry.repositoryItemId === repository.repositoryItemId
															? { ...entry, baseBranches }
															: entry,
													),
												})
											}
										/>
									))}
								</ItemGroup>
							</ItemScope>
						)}
					</div>
				) : null}
			</div>

			<div className="flex flex-col gap-2">
				<ScopeLabel
					id={`${personScopeId}-label`}
					label="People"
					summary={`${String(selectedPeople)} of ${String(settings.scopeSummary.eligiblePeople)} eligible people`}
				/>
				<FieldDescription id={`${personScopeId}-description`}>
					Only eligible human members can be selected, including members who have not signed in yet.
					Outside contributors, unlinked reviewers, and bots stay out of scope.
				</FieldDescription>
				<RadioGroup
					aria-labelledby={`${personScopeId}-label`}
					aria-describedby={`${personScopeId}-description`}
					value={draft.people}
					disabled={busy}
					onValueChange={(mode) => setDraft({ ...draft, people: mode })}
				>
					<label className="flex items-center gap-2" htmlFor={`${personScopeId}-all`}>
						<RadioGroupItem id={`${personScopeId}-all`} value="ALL" />
						All eligible members
					</label>
					<label className="flex items-center gap-2" htmlFor={`${personScopeId}-selected`}>
						<RadioGroupItem id={`${personScopeId}-selected`} value="SELECTED" />
						Selected people
					</label>
				</RadioGroup>
				{draft.people === "SELECTED" ? (
					<div className="space-y-3">
						{people.status === "error" ? (
							<QueryErrorAlert
								error={people.error}
								title="We could not load eligible members"
								pending={people.pending}
								onRetry={people.onRetry}
							/>
						) : null}
						<FacetMultiSelect
							id="scope-people"
							title="Choose people"
							variant="field"
							options={personOptions}
							selected={draft.accountIds}
							onChange={(accountIds) => setDraft({ ...draft, accountIds })}
							disabled={busy || people.status !== "ready"}
							emptyLabel="No eligible members"
						/>
						{draft.accountIds.length === 0 ? (
							<EmptySelection noun="people" allLabel="all eligible members" />
						) : (
							<ul className="flex flex-wrap gap-2">
								{draft.accountIds.map((accountId) => {
									const { label, content } = selectedPerson(accountId);
									return (
										<li key={accountId}>
											<RemovableToken
												content={content}
												label={label}
												removeLabel={`Remove ${label} from the review scope`}
												disabled={busy}
												onRemove={() =>
													setDraft({
														...draft,
														accountIds: draft.accountIds.filter((id) => id !== accountId),
													})
												}
											/>
										</li>
									);
								})}
							</ul>
						)}
					</div>
				) : null}
			</div>

			<div className="flex min-h-12 flex-wrap items-center justify-between gap-3 border-t pt-4">
				<ScopeWorkflowStatus workflow={workflow} dirty={dirty} />
				<div className="flex flex-wrap gap-2">
					<Button
						variant="outline"
						disabled={!dirty || busy}
						onClick={() => {
							setDraft(persisted);
							setWorkflow({ status: "editing" });
						}}
					>
						Discard changes
					</Button>
					<Button
						className="min-w-36"
						pending={busy}
						disabled={!dirty || busy || conflicted}
						onClick={() => {
							void review();
						}}
					>
						{reviewButtonLabel}
					</Button>
				</div>
			</div>

			<AlertDialog
				open={workflow.status === "confirm"}
				onOpenChange={(open) => {
					if (!open) {
						setWorkflow({ status: "editing" });
					}
				}}
			>
				<AlertDialogContent className="max-w-[calc(100vw-2rem)] min-w-0 overflow-hidden sm:max-w-lg">
					<AlertDialogHeader>
						<AlertDialogTitle>Widen the review scope?</AlertDialogTitle>
						<AlertDialogDescription>
							Hephaestus can review more work. This does not review earlier work again or release
							existing feedback. Feedback mode, developer preferences, and workspace delivery still
							apply.
						</AlertDialogDescription>
					</AlertDialogHeader>
					{workflow.status === "confirm" ? <ScopeImpact preview={workflow.preview} /> : null}
					<AlertDialogFooter>
						<AlertDialogCancel>Keep editing</AlertDialogCancel>
						<AlertDialogAction
							onClick={() => {
								if (workflow.status === "confirm") {
									void save(workflow.scope, workflow.sourceEtag);
								}
							}}
						>
							Widen review scope
						</AlertDialogAction>
					</AlertDialogFooter>
				</AlertDialogContent>
			</AlertDialog>
		</section>
	);
}

function withPersistedOptions(
	state: ScopeOptionState<FacetOption>,
	selected: readonly string[],
	unknown: (value: string) => FacetOption,
	unavailable: (value: string) => FacetOption,
): FacetOption[] {
	if (state.status !== "ready") {
		return selected.map(unknown);
	}
	return [
		...state.options,
		...selected
			.filter((value) => !state.options.some((option) => option.value === value))
			.map(unavailable),
	];
}

function ScopeWorkflowStatus({ workflow, dirty }: { workflow: Workflow; dirty: boolean }) {
	if (workflow.status === "error") {
		return (
			<p role="alert" className="max-w-md text-sm text-destructive">
				{workflow.action === "preview"
					? "We could not estimate the impact. Your draft is unchanged. Try again."
					: "We could not save the review scope. Your draft is unchanged. Try again."}
			</p>
		);
	}
	let status = dirty ? "You have unsaved review scope changes." : "Review scope is up to date.";
	if (workflow.status === "checking") {
		status = "Checking impact…";
	} else if (workflow.status === "saving") {
		status = "Saving review scope…";
	}
	return (
		<p role="status" className="max-w-md text-sm text-muted-foreground">
			{status}
		</p>
	);
}

function ScopeImpact({ preview }: { preview: PracticeReviewScopePreview }) {
	return (
		<div className="min-w-0 space-y-2 text-sm break-words">
			<p>
				Monitored repositories in scope: <strong>{preview.current.selectedRepositories}</strong>
				{" → "}
				<strong>{preview.proposed.selectedRepositories}</strong> of{" "}
				{preview.proposed.monitoredRepositories}
			</p>
			<p>
				Eligible members in scope: <strong>{preview.current.selectedPeople}</strong>
				{" → "}
				<strong>{preview.proposed.selectedPeople}</strong> of {preview.proposed.eligiblePeople}
			</p>
			<p className="text-xs text-muted-foreground">
				For scale, {preview.proposed.recentReviewVolume} reviews started in this workspace during
				the last {preview.proposed.estimateWindowDays} days.
			</p>
		</div>
	);
}

// An empty selected scope must remain distinct from all.
function EmptySelection({ noun, allLabel }: { noun: "repositories" | "people"; allLabel: string }) {
	return (
		<Alert variant="warning" role="status">
			<AlertCircle />
			<AlertTitle>No {noun} are selected</AlertTitle>
			<AlertDescription>
				{noun === "people"
					? "With no people selected, Hephaestus reviews nobody’s work."
					: "With no repositories selected, Hephaestus reviews no repository work."}{" "}
				Choose {noun === "people" ? "a person" : "a repository"} or select {allLabel}.
			</AlertDescription>
		</Alert>
	);
}

function ScopeLabel({ id, label, summary }: { id: string; label: string; summary: string }) {
	return (
		<div className="flex flex-wrap items-baseline justify-between gap-x-3 gap-y-1">
			<FieldTitle id={id}>{label}</FieldTitle>
			<span className="text-sm text-muted-foreground">{summary}</span>
		</div>
	);
}

/** What the loaded repository records say about a selected item, and nothing they do not. */
type RepositoryRecordState = "listed" | "removed" | "unnamed" | "unlisted" | "not-loaded";

function recordState(
	option: RepositoryRow | undefined,
	listComplete: boolean,
): RepositoryRecordState {
	if (option === undefined) {
		return listComplete ? "unlisted" : "not-loaded";
	}
	if (option.removed) {
		return "removed";
	}
	return isVisibleReference(option.reference) ? "listed" : "unnamed";
}

const RECORD_NOTES: Record<RepositoryRecordState, string | undefined> = {
	listed: undefined,
	removed: "The workspace removed this repository.",
	unnamed: "The repository name is unavailable.",
	unlisted: "No record of this workspace has this repository.",
	"not-loaded": "Not among the repositories loaded so far.",
};

const RECORD_BADGES: Record<RepositoryRecordState, string | undefined> = {
	listed: undefined,
	removed: "Removed",
	unnamed: "Name unavailable",
	unlisted: "Source unavailable",
	"not-loaded": undefined,
};

function scopeDescription(record: RepositoryRecordState, baseBranches: string[]): string {
	const branches = branchesDescription(baseBranches);
	const note = RECORD_NOTES[record];
	return note === undefined ? branches : `${note} ${branches}.`;
}

function branchesDescription(baseBranches: string[]): string {
	if (baseBranches.length === 0) {
		return "Every base branch";
	}
	return `Only ${baseBranches.join(", ")}`;
}

function RepositoryScopeRow({
	itemId,
	row,
	listComplete,
	baseBranches,
	disabled,
	onChange,
}: {
	itemId: string;
	row?: RepositoryRow;
	listComplete: boolean;
	baseBranches: string[];
	disabled: boolean;
	onChange: (next: string[]) => void;
}) {
	const name = row?.name ?? `Repository ${itemId}`;
	const record = recordState(row, listComplete);
	const editorId = useId();
	return (
		<Collapsible>
			<Item variant="outline" size="sm" role="listitem" className="flex-wrap">
				<ItemContent className="min-w-0">
					<ItemTitle className="w-full min-w-0 gap-2">
						{row && isVisibleReference(row.reference) ? (
							<ItemReference
								to={row.reference}
								itemId={row.id}
								level="placed"
								interactive={!row.removed}
							/>
						) : (
							<span className="truncate font-mono" title={name}>
								{name}
							</span>
						)}
						{RECORD_BADGES[record] === undefined || isRemovedReference(row?.reference) ? null : (
							<Badge variant="outline">{RECORD_BADGES[record]}</Badge>
						)}
					</ItemTitle>
					<ItemDescription className="break-all">
						{scopeDescription(record, baseBranches)}
					</ItemDescription>
				</ItemContent>
				<ItemActions>
					<CollapsibleTrigger
						render={
							<Button variant="outline" size="sm" disabled={disabled} className="group/branches">
								Base branches<span className="sr-only"> for {name}</span>
								<ChevronDownIcon
									aria-hidden
									className="transition-transform group-aria-expanded/branches:rotate-180"
								/>
							</Button>
						}
					/>
				</ItemActions>
				<CollapsibleContent className="w-full">
					<BaseBranchEditor
						id={editorId}
						repositoryName={name}
						values={baseBranches}
						disabled={disabled}
						onChange={onChange}
					/>
				</CollapsibleContent>
			</Item>
		</Collapsible>
	);
}

function BaseBranchEditor({
	id,
	repositoryName,
	values,
	disabled,
	onChange,
}: {
	id: string;
	repositoryName: string;
	values: string[];
	disabled: boolean;
	onChange: (next: string[]) => void;
}) {
	const [draft, setDraft] = useState("");
	const trimmed = draft.trim();
	const duplicate = trimmed.length > 0 && values.includes(trimmed);
	const add = () => {
		if (disabled || trimmed.length === 0 || duplicate) {
			return;
		}
		onChange([...values, trimmed]);
		setDraft("");
	};
	return (
		<Field invalid={duplicate} className="border-t pt-3">
			<FieldLabel>
				Base branch limits<span className="sr-only"> for {repositoryName}</span>
			</FieldLabel>
			<FieldDescription>
				Leave empty to cover every base branch. Otherwise enter exact branch names.
			</FieldDescription>
			<form
				onSubmit={(event) => {
					event.preventDefault();
					add();
				}}
			>
				<InputGroup data-invalid={duplicate || undefined}>
					<InputGroupInput
						id={id}
						name={`base-branch-${repositoryName}`}
						value={draft}
						autoComplete="off"
						spellCheck={false}
						placeholder="main"
						disabled={disabled}
						onChange={(event) => setDraft(event.target.value)}
					/>
					<InputGroupAddon align="inline-end">
						<InputGroupButton
							variant="outline"
							disabled={disabled || trimmed.length === 0 || duplicate}
							type="submit"
						>
							Add<span className="sr-only"> to base branches for {repositoryName}</span>
						</InputGroupButton>
					</InputGroupAddon>
				</InputGroup>
			</form>
			{duplicate ? <FieldError match>{trimmed} is already listed.</FieldError> : null}
			{values.length > 0 ? (
				<ul className="flex flex-wrap gap-2">
					{values.map((value) => (
						<li key={value}>
							<RemovableToken
								label={value}
								className="font-mono"
								removeLabel={`Remove ${value} from base branches for ${repositoryName}`}
								disabled={disabled}
								onRemove={() => onChange(values.filter((entry) => entry !== value))}
							/>
						</li>
					))}
				</ul>
			) : null}
		</Field>
	);
}
