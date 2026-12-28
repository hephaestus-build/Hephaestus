import { type ReactNode, use, useId, useState } from "react";
import { UnsavedPracticeDraft } from "@/areas/practices/admin/practice-editor/unsaved-practice-draft";

import type {
	AcceptPracticeReleaseRequest,
	CatalogPracticeRelease,
	PracticeDefinition,
	PracticeReleaseChoice,
	PracticeReleaseProposal,
} from "@/api/types.gen";
import { PracticeDefinitionFieldValue } from "@/areas/practices/admin/practices/PracticeDefinitionFieldValue";
import { describeCatalogWorkflow } from "@/areas/practices/vocabulary/catalog-workflow";
import { PracticePackageChanges } from "@/components/practice-vocabulary/PracticePackageChanges";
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
import { Field, FieldLabel } from "@/components/ui/field";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import {
	PRACTICE_DEFINITION_FIELDS,
	type PracticeDefinitionField,
} from "@/lib/practice-definition";
import { PracticeChange } from "./PracticeChange";

type Choices = AcceptPracticeReleaseRequest["choices"];
type Source = Choices[string];

export type ReleaseDecision = Pick<PracticeReleaseProposal, "practiceSlug" | "etag"> &
	(
		| { action: "accept"; choices: Choices; workflowChoice: PracticeReleaseChoice }
		| { action: "decline" }
	);

export interface PracticeReleaseReviewProps {
	proposal: Pick<
		PracticeReleaseProposal,
		"practiceSlug" | "base" | "current" | "offered" | "fields" | "etag" | "packageChanges"
	> &
		Partial<Pick<CatalogPracticeRelease, "currentPackage" | "offeredPackage">>;
	disabled?: boolean;
	/** The inbox can change before the reads after a decision finish. Lock other offers without claiming a decision on them. */
	pending: Pick<ReleaseDecision, "practiceSlug" | "etag" | "action"> | null;
	/**
	 * What declining leaves in place and how to undo it. The instance catalog and a workspace both
	 * render this review, and each has its own source of updates and its own way back to it.
	 */
	declineNote?: string;
	onDecide?: (decision: ReleaseDecision) => void;
	/** Replaces the workflow choice and the actions where a decision needs more than the chosen fields. */
	renderDecision?: (choices: Choices, ready: boolean) => ReactNode;
}

/** Compare a catalog update with the adopted and current versions. Conflicts require an explicit choice. */
export function PracticeReleaseReview({
	proposal,
	disabled = false,
	pending,
	declineNote,
	onDecide,
	renderDecision,
}: PracticeReleaseReviewProps) {
	const id = useId();
	const action =
		pending?.practiceSlug === proposal.practiceSlug && pending.etag === proposal.etag
			? pending.action
			: null;
	const locked = disabled || pending !== null;
	// Without the adopted version, local edits cannot be distinguished from the update's changes.
	const base: PracticeDefinition | null = proposal.base;
	const baseKnown = base !== null;
	const initialChoices = () =>
		new Map<PracticeDefinitionField, Source>(
			proposal.fields
				.filter(
					(field) =>
						baseKnown && !field.conflict && (field.offeredChanged || renderDecision !== undefined),
				)
				.map((field) => [field.field, field.suggestion]),
		);
	const defaultWorkflow = proposal.packageChanges ? "OFFERED" : "CURRENT";
	const [workflowChoice, chooseWorkflow] = useState<PracticeReleaseChoice>(defaultWorkflow);
	const [choices, setChoices] = useState(initialChoices);
	const [basis, remember] = useState(proposal.etag);
	if (basis !== proposal.etag) {
		remember(proposal.etag);
		setChoices(initialChoices());
		chooseWorkflow(defaultWorkflow);
	}
	const remaining = proposal.fields.filter(
		(field) => field.offeredChanged && !choices.has(field.field),
	).length;
	const ready = remaining === 0;
	const unsavedDraft = use(UnsavedPracticeDraft);
	const [confirmingAccept, setConfirmingAccept] = useState(false);
	const target = { practiceSlug: proposal.practiceSlug, etag: proposal.etag };
	const accept = () =>
		onDecide?.({
			...target,
			action: "accept",
			choices: Object.fromEntries(choices),
			workflowChoice,
		});
	const submit = () => {
		if (locked || !ready) {
			return;
		}
		if (unsavedDraft) {
			setConfirmingAccept(true);
			return;
		}
		accept();
	};

	return (
		<section
			className="min-w-0 space-y-5"
			aria-label={`Review update for ${proposal.offered.name}`}
		>
			<div className="space-y-1">
				<h2 className="text-lg font-semibold">{proposal.offered.name}</h2>
				<p className="text-sm text-muted-foreground">
					Compare each changed field. Your current practice stays in use until you accept this
					update.
				</p>
			</div>
			{!baseKnown && (
				<Alert variant="warning">
					<AlertTitle>The version you adopted is not recorded</AlertTitle>
					<AlertDescription>
						We cannot tell your edits from the changes in this update. Choose a version for each
						changed field.
					</AlertDescription>
				</Alert>
			)}
			<div className="divide-y">
				{proposal.fields.map(({ field, offeredChanged, conflict, suggestion }) => {
					const { label } = PRACTICE_DEFINITION_FIELDS[field];
					let badge;
					if (conflict) {
						badge = <Badge variant="warning">Conflict</Badge>;
					} else if (!offeredChanged) {
						badge = <Badge variant="secondary">Local edit</Badge>;
					}
					return (
						<PracticeChange
							key={field}
							label={label}
							badge={badge}
							versions={[
								{
									label: "Base",
									value:
										base === null ? (
											"Not recorded"
										) : (
											<PracticeDefinitionFieldValue definition={base} field={field} />
										),
								},
								{
									label: "Current",
									value: (
										<PracticeDefinitionFieldValue definition={proposal.current} field={field} />
									),
								},
								{
									label: "Proposed",
									value: (
										<PracticeDefinitionFieldValue definition={proposal.offered} field={field} />
									),
								},
							]}
						>
							{offeredChanged || renderDecision !== undefined ? (
								<RadioGroup<Source | "">
									aria-label={`Use a version for ${label}`}
									value={choices.get(field) ?? ""}
									disabled={locked}
									className="flex flex-wrap items-center gap-x-5 gap-y-1"
									onValueChange={(choice) => {
										if (choice !== "") {
											setChoices((previous) => new Map(previous).set(field, choice));
										}
									}}
								>
									<span aria-hidden className="text-sm text-muted-foreground">
										Use
									</span>
									<label
										className="flex min-h-8 items-center gap-2"
										htmlFor={`${id}-${field}-current`}
									>
										<RadioGroupItem id={`${id}-${field}-current`} value="CURRENT" /> Current
									</label>
									<label
										className="flex min-h-8 items-center gap-2"
										htmlFor={`${id}-${field}-offered`}
									>
										<RadioGroupItem id={`${id}-${field}-offered`} value="OFFERED" /> Proposed
									</label>
									{renderDecision !== undefined && (
										<span className="text-sm text-muted-foreground">
											Suggested: {suggestion === "OFFERED" ? "Proposed" : "Current"}
										</span>
									)}
								</RadioGroup>
							) : (
								<p className="text-sm text-muted-foreground">Keep current</p>
							)}
						</PracticeChange>
					);
				})}
			</div>
			<p role="status" className="text-sm text-muted-foreground empty:sr-only">
				{!ready &&
					`Choose a version for ${remaining === 1 ? "one more field" : `${remaining} more fields`} to accept the update.`}
			</p>
			{renderDecision ? (
				renderDecision(Object.fromEntries(choices), ready)
			) : (
				<>
					{proposal.packageChanges && (
						<section className="space-y-2 text-sm">
							<h3 className="font-semibold">Workflow</h3>
							<ReleaseWorkflowChoice
								current={describeCatalogWorkflow(
									proposal.currentPackage,
									proposal.current.reviewedBy.by,
								)}
								offered={describeCatalogWorkflow(
									proposal.offeredPackage,
									proposal.offered.reviewedBy.by,
								)}
								value={workflowChoice}
								disabled={locked}
								onChange={chooseWorkflow}
							/>
							{workflowChoice === "OFFERED" && (
								<PracticeReleasePackageWarning changes={proposal.packageChanges} />
							)}
						</section>
					)}
					<div className="flex flex-wrap gap-2">
						<Button
							pending={action === "accept"}
							type="button"
							disabled={locked || !ready}
							onClick={submit}
						>
							{action === "accept" ? "Accepting selected fields…" : "Accept selected fields"}
						</Button>
						<Button
							pending={action === "decline"}
							type="button"
							variant="outline"
							disabled={locked}
							onClick={() => onDecide?.({ ...target, action: "decline" })}
						>
							{action === "decline" ? "Declining update…" : "Decline this update"}
						</Button>
					</div>
					<p className="text-xs text-muted-foreground">{declineNote}</p>
					<AlertDialog
						container={document.body}
						open={confirmingAccept}
						onOpenChange={setConfirmingAccept}
					>
						<AlertDialogContent>
							<AlertDialogHeader>
								<AlertDialogTitle>Accept selected fields?</AlertDialogTitle>
								<AlertDialogDescription>
									The practice reloads with the fields you chose. Your unsaved changes to the
									practice are discarded.
								</AlertDialogDescription>
							</AlertDialogHeader>
							<AlertDialogFooter>
								<AlertDialogCancel>Cancel</AlertDialogCancel>
								<AlertDialogAction
									disabled={locked}
									onClick={() => {
										setConfirmingAccept(false);
										accept();
									}}
								>
									Accept selected fields
								</AlertDialogAction>
							</AlertDialogFooter>
						</AlertDialogContent>
					</AlertDialog>
				</>
			)}
		</section>
	);
}

export function PracticeReleasePackageWarning({
	changes,
}: {
	changes: NonNullable<PracticeReleaseProposal["packageChanges"]>;
}) {
	return (
		<Alert variant="warning">
			<AlertTitle>
				{changes.after == null
					? "The proposed version removes the workflow package"
					: "The proposed version changes the workflow package"}
			</AlertTitle>
			<AlertDescription>
				<PracticePackageChanges changes={changes} />
			</AlertDescription>
		</Alert>
	);
}

export function ReleaseWorkflowChoice({
	current,
	offered,
	value,
	disabled,
	onChange,
}: {
	current: string;
	offered: string;
	value: PracticeReleaseChoice;
	disabled: boolean;
	onChange: (value: PracticeReleaseChoice) => void;
}) {
	const id = useId();
	return (
		<RadioGroup<PracticeReleaseChoice>
			aria-label="Which workflow should check the practice?"
			value={value}
			disabled={disabled}
			onValueChange={onChange}
		>
			{(["CURRENT", "OFFERED"] as const).map((source) => (
				<Field key={source} orientation="horizontal">
					<RadioGroupItem id={`${id}-${source}`} value={source} />
					<FieldLabel htmlFor={`${id}-${source}`} className="wrap-anywhere">
						{source === "CURRENT" ? `Current · ${current}` : `Proposed · ${offered}`}
					</FieldLabel>
				</Field>
			))}
		</RadioGroup>
	);
}
