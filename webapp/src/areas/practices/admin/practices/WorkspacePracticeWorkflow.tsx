import { useState } from "react";
import type { PracticeFileCheckRequest } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { PracticeDefinitionSkeleton } from "@/components/practice-vocabulary/PracticeDefinitionSkeleton";
import { WorkTypeLabel } from "@/components/practice-vocabulary/WorkTypeLabel";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { Field, FieldLabel, FieldContent, FieldDescription } from "@/components/ui/field";
import { Textarea } from "@/components/ui/textarea";
import type { PanelState } from "@/lib/panel-state";
import { PracticeChange } from "./PracticeChange";
import { testStatus, versionStatus } from "./workflow-status";
import { WorkspaceExpectation, reasonProblem, type Answer } from "./WorkspaceExpectation";
import { WorkspacePracticeFolder } from "./WorkspacePracticeFolder";
import { WorkspaceWorkflowTest, type WorkspaceWorkflowTestProps } from "./WorkspaceWorkflowTest";

interface Pin {
	practiceSlug: string;
	expectedVersionId: string;
	versionId: string;
}
interface Target {
	pin: Omit<Pin, "versionId"> & { versionId?: string };
	name: string;
	before: string;
	after: string;
	needsExpectation: boolean;
	testState: keyof typeof testStatus;
	blockedReason?: string;
}
type Candidate = {
	title: string;
	differences: { field: string; before: string; after: string }[];
	targets: Target[];
	onTest?: (targets: Pin[]) => void;
	onCompare?: (targets: Pin[]) => void;
} & (
	| {
			kind: "draft";
			onPublish: (targets: (Pin & Partial<Answer>)[], confirmNotTested: boolean) => void;
	  }
	| { kind: "published"; onUse: (targets: Pin[]) => void }
	| {
			kind: "offer";
			previewId: string;
			mixed: boolean;
			suggestion?: string;
			onAccept: (targets: (Pin & Partial<Answer>)[], confirmNotTested: boolean) => void;
			onDecline: () => void;
	  }
);
type Shared = Pick<Pin, "practiceSlug" | "expectedVersionId">;
export interface WorkflowSetup {
	practiceSlug: string;
	current: null | {
		title: string;
		itemKind: string;
		description: string;
		blockedReason?: string;
		testState: keyof typeof testStatus;
	};
	candidate: Candidate | null;
	shared?: (Shared & { name: string })[];
	choices?: { id: string; title: string; onSave: (shared: Shared[]) => void }[];
	standard?: {
		replaces?: "package" | "script";
		versionId?: string;
		instructions: string;
		onSave: (instructions: string) => void;
	};
	calibration?: { title: string; onTest: () => void; onCompare?: () => void };
	test?: WorkspaceWorkflowTestProps & { title: string };
	onImport: (folder: PracticeFileCheckRequest, shared: Shared[]) => void;
	onCode?: () => void;
	onTrace?: () => void;
	previous?: Extract<Candidate, { kind: "published" }>;
	onReviewDeclined?: () => void;
	pending: boolean;
	refusal?: {
		detail: string;
		stale?: {
			difference: string;
			onRefresh: () => void;
			onSaveOnTop?: (instructions: string) => void;
		};
	};
}

export function WorkspacePracticeWorkflow({
	state,
	reviewOnly = false,
}: {
	state: PanelState<WorkflowSetup>;
	reviewOnly?: boolean;
}) {
	if (state.status === "loading") {
		return <PracticeDefinitionSkeleton />;
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				title="We could not load the workflow"
				error={state.error}
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	return <WorkflowForm key={state.practiceSlug} {...state} reviewOnly={reviewOnly} />;
}

function WorkflowForm({
	reviewOnly,
	practiceSlug,
	current,
	candidate,
	choices,
	shared,
	standard,
	calibration,
	test,
	onImport,
	onCode,
	onTrace,
	previous,
	onReviewDeclined,
	pending,
	refusal,
}: WorkflowSetup & { reviewOnly: boolean }) {
	const [edit, setEdit] = useState<Edit>();

	const [preview, setPreview] = useState<string>();
	const previousId = previous?.targets.find((target) => target.pin.practiceSlug === practiceSlug)
		?.pin.versionId;
	const instructions = edit?.text ?? standard?.instructions ?? "";
	const dirty = edit !== undefined && edit.text !== standard?.instructions;
	if (edit && !dirty) {
		setEdit(undefined);
	}
	const goingBack = previous !== undefined && preview !== undefined && preview === previousId;
	const stale = refusal?.stale;
	const disabled = pending || Boolean(stale);
	const options = reviewOnly ? null : (
		<>
			{" "}
			{(standard ?? edit) && (
				<Instructions
					edit={edit}
					setEdit={setEdit}
					standard={standard}
					pending={pending}
					disabled={disabled}
				/>
			)}
			<PackageDrafts
				choices={choices}
				shared={shared}
				onImport={onImport}
				disabled={disabled || dirty}
			/>
		</>
	);
	return (
		<div className="space-y-5 text-sm wrap-anywhere">
			<CurrentWorkflow
				current={current}
				previous={reviewOnly || previousId === undefined ? undefined : previous}
				onCode={onCode}
				onTrace={onTrace}
				onReviewDeclined={onReviewDeclined}
				disabled={disabled || dirty}
				goingBack={goingBack}
				onToggle={() => setPreview(goingBack ? undefined : previousId)}
			/>
			{refusal && (
				<WorkflowRefusal
					refusal={refusal}
					pending={pending}
					instructions={dirty ? instructions : undefined}
				/>
			)}
			{goingBack && (
				<Section level={3} size="sm" title={`Go back to ${previous.title}`}>
					<WorkflowChange
						key={JSON.stringify(previous.targets.map((target) => target.pin))}
						candidate={previous}
						practiceSlug={practiceSlug}
						disabled={disabled || dirty}
					/>
				</Section>
			)}
			<Section level={3} size="sm" title="How can I test a change?" hidden={goingBack}>
				{current?.blockedReason !== undefined && options ? (
					<Collapsible>
						<CollapsibleSummary>Change</CollapsibleSummary>
						<CollapsibleContent keepMounted className="space-y-3">
							{options}
						</CollapsibleContent>
					</Collapsible>
				) : (
					options
				)}
				{calibration && (
					<Section
						level={4}
						size="sm"
						title="Calibration"
						description={`Test on saved work with ${calibration.title}.`}
					>
						<div className="flex flex-wrap gap-2">
							<Button variant="outline" disabled={disabled || dirty} onClick={calibration.onTest}>
								Test on saved work
							</Button>
							{calibration.onCompare && (
								<Button
									variant="outline"
									disabled={disabled || dirty}
									onClick={calibration.onCompare}
								>
									Compare versions
								</Button>
							)}
						</div>
					</Section>
				)}
				{test && (
					<Collapsible>
						<CollapsibleSummary disabled={disabled || dirty}>Test workflow</CollapsibleSummary>
						<CollapsibleContent keepMounted className="space-y-2">
							<p>{test.title}</p>
							<WorkspaceWorkflowTest {...test} disabled={disabled || dirty} />
						</CollapsibleContent>
					</Collapsible>
				)}
				{!candidate && (
					<p>
						{reviewOnly
							? "This version is no longer waiting for review."
							: "Save a draft to see what would change."}
					</p>
				)}
				{candidate && (
					<WorkflowChange
						key={candidate.kind}
						candidate={candidate}
						practiceSlug={practiceSlug}
						disabled={disabled || dirty}
					/>
				)}
			</Section>
		</div>
	);
}

function WorkflowChange({
	candidate,
	practiceSlug,
	disabled,
}: {
	candidate: Candidate;
	practiceSlug: string;
	disabled: boolean;
}) {
	const [chosen, setChosen] = useState([practiceSlug]);
	const [answers, setAnswers] = useState(new Map<string, Answer>());
	// Prose can survive a stale write. Consent applies only to the exact versions shown.
	const selection = JSON.stringify([
		candidate.kind === "offer" ? candidate.previewId : null,
		candidate.targets.map(({ pin, blockedReason, needsExpectation }) => [
			pin,
			blockedReason,
			needsExpectation,
		]),
	]);
	const [seen, setSeen] = useState(selection);
	const [confirmation, setConfirmation] = useState<string>();
	if (seen !== selection) {
		setSeen(selection);
		setChosen([practiceSlug]);
		setConfirmation(undefined);
		setAnswers(new Map([...answers].map(([slug, { reason }]) => [slug, { reason }])));
	}

	const selected = candidate.targets.filter(
		(target): target is Target & { pin: Pin } =>
			target.pin.versionId !== undefined &&
			chosen.includes(target.pin.practiceSlug) &&
			target.blockedReason === undefined,
	);
	const pins = selected.map((target) => target.pin);
	const withoutTest = selected.filter((target) => target.testState === "NOT_TESTED");
	const untested = withoutTest.length > 0;
	const testStates = selected.map((target) => target.testState).join(",");
	const confirmed = confirmation === testStates;
	if (confirmation !== undefined && !confirmed) {
		setConfirmation(undefined);
	}
	if (!candidate.targets.some((target) => target.pin.practiceSlug === practiceSlug)) {
		return (
			<Alert variant="warning">
				<AlertTitle>This preview does not include the open practice</AlertTitle>
				<AlertDescription className="whitespace-pre-wrap">
					Reopen the practice to check which versions are available.
				</AlertDescription>
			</Alert>
		);
	}
	const needsAnswer = (target: Target) => candidate.kind !== "published" && target.needsExpectation;

	const blocked = disabled || selected.length === 0;
	const ready =
		!blocked &&
		(!untested || confirmed) &&
		selected.every((target) => {
			const answer = answers.get(target.pin.practiceSlug);
			return (
				!needsAnswer(target) ||
				Boolean(answer?.expectation && reasonProblem(answer.reason) === null)
			);
		});
	const decisions = selected.map((target) => {
		const answer = answers.get(target.pin.practiceSlug);
		return needsAnswer(target) && answer
			? { ...target.pin, expectation: answer.expectation, reason: answer.reason.trim() }
			: target.pin;
	});
	return (
		<>
			<div className="flex flex-wrap items-center gap-2">
				<strong>{candidate.title}</strong>
				<StatusBadge
					def={candidate.kind === "draft" ? versionStatus.DRAFT : versionStatus.PUBLISHED}
				/>
			</div>
			{candidate.differences.length > 0 && (
				<div className="divide-y">
					{candidate.differences.map((change) => (
						<PracticeChange
							key={change.field}
							label={change.field}
							versions={[
								{
									label: "Before",
									value: <p className="whitespace-pre-wrap">{change.before}</p>,
								},
								{
									label: "After",
									value: <p className="whitespace-pre-wrap">{change.after}</p>,
								},
							]}
						/>
					))}
				</div>
			)}
			<div className="flex flex-wrap gap-2">
				{candidate.onTest && (
					<Button
						size="sm"
						disabled={blocked}
						variant={untested ? "default" : "outline"}
						onClick={() => candidate.onTest?.(pins)}
					>
						Test workflow
					</Button>
				)}
				{candidate.onCompare && (
					<Button
						size="sm"
						variant="outline"
						disabled={blocked}
						onClick={() => candidate.onCompare?.(pins)}
					>
						Compare versions
					</Button>
				)}
			</div>
			<Section
				level={4}
				size="sm"
				title="What would change?"
				description="Choose which practices should use this version for future reviews."
			>
				{candidate.kind === "offer" && candidate.suggestion !== undefined && (
					<p>Catalog suggestion: {candidate.suggestion}</p>
				)}
				{candidate.targets.map((target) => {
					const slug = target.pin.practiceSlug;
					const checked = selected.some((row) => row === target);
					const answer = answers.get(slug) ?? { reason: "" };
					return (
						<div key={slug} className="space-y-2">
							<Field orientation="horizontal">
								<Checkbox
									checked={checked}
									disabled={
										disabled ||
										target.pin.versionId === undefined ||
										target.blockedReason !== undefined
									}
									onCheckedChange={(value) => {
										setConfirmation(undefined);
										setChosen(value ? [...chosen, slug] : chosen.filter((item) => item !== slug));
									}}
								/>
								<FieldContent>
									<FieldLabel>{target.name}</FieldLabel>
									<FieldDescription>
										{target.before} → {target.after}
									</FieldDescription>
									{target.blockedReason !== undefined && (
										<FieldDescription>{target.blockedReason}</FieldDescription>
									)}
								</FieldContent>
							</Field>
							<StatusBadge def={testStatus[target.testState]} />
							{checked && needsAnswer(target) && (
								<WorkspaceExpectation
									name={target.name}
									disabled={disabled}
									answer={answer}
									onChange={(next) => setAnswers(new Map(answers).set(slug, next))}
								/>
							)}
						</div>
					);
				})}
				{candidate.kind === "draft" && (
					<p>Publishing makes this version available here. The version in use stays the same.</p>
				)}
				{untested && (
					<Field orientation="horizontal">
						<Checkbox
							disabled={blocked}
							checked={confirmed}
							onCheckedChange={(checked) => setConfirmation(checked ? testStates : undefined)}
						/>
						<FieldLabel>
							{candidate.kind === "draft" ? "Publish" : "Use"} without a test for{" "}
							{withoutTest.map((target) => `${target.name} (${target.after})`).join(", ")}
						</FieldLabel>
					</Field>
				)}
				<div className="flex flex-wrap gap-2">
					{candidate.kind === "draft" ? (
						<Button
							variant={untested ? "outline" : "default"}
							disabled={!ready}
							data-agent-confirm="Publish the selected practice versions."
							onClick={() => candidate.onPublish(decisions, untested && confirmed)}
						>
							{untested ? "Publish without testing" : "Publish"}
						</Button>
					) : (
						<Button
							disabled={!ready}
							data-agent-confirm="Use the selected practice versions for future reviews."
							onClick={() =>
								candidate.kind === "offer"
									? candidate.onAccept(decisions, candidate.mixed && untested && confirmed)
									: candidate.onUse(pins)
							}
						>
							Use this version
						</Button>
					)}
					{candidate.kind === "offer" && (
						<Button variant="outline" disabled={disabled} onClick={candidate.onDecline}>
							Decline update
						</Button>
					)}
				</div>
			</Section>
		</>
	);
}

function WorkflowRefusal({
	refusal,
	pending,
	instructions,
}: {
	refusal: NonNullable<WorkflowSetup["refusal"]>;
	pending: boolean;
	instructions?: string;
}) {
	const { stale } = refusal;
	return (
		<Alert variant="destructive">
			<AlertTitle>{stale ? "The version changed" : "We could not apply this change"}</AlertTitle>
			<AlertDescription className="whitespace-pre-wrap">
				{refusal.detail}
				{stale && (
					<>
						<p className="whitespace-pre-wrap">{stale.difference}</p>
						<Button variant="outline" disabled={pending} onClick={stale.onRefresh}>
							Refresh preview
						</Button>
						{stale.onSaveOnTop && instructions !== undefined && (
							<Button
								disabled={pending || !instructions.trim()}
								onClick={() => stale.onSaveOnTop?.(instructions)}
							>
								Save on the new version
							</Button>
						)}
					</>
				)}
			</AlertDescription>
		</Alert>
	);
}

function CurrentWorkflow({
	current,
	previous,
	onCode,
	onTrace,
	onReviewDeclined,
	disabled,
	goingBack,
	onToggle,
}: Pick<WorkflowSetup, "current" | "previous" | "onCode" | "onTrace" | "onReviewDeclined"> & {
	disabled: boolean;
	goingBack: boolean;
	onToggle: () => void;
}) {
	return (
		<Section level={3} size="sm" title="What checks this practice?">
			{current ? (
				<>
					<div className="flex flex-wrap items-center gap-2">
						{current.title}
						{current.blockedReason === undefined && <StatusBadge def={versionStatus.IN_USE} />}
						{current.blockedReason === undefined && current.testState !== "NOT_NEEDED" && (
							<StatusBadge def={testStatus[current.testState]} />
						)}
					</div>
					<p>
						<WorkTypeLabel itemKind={current.itemKind} />
						{current.description && (
							<>
								{" "}
								· <span>{current.description}</span>
							</>
						)}
					</p>
					{current.blockedReason !== undefined && <p>{current.blockedReason}</p>}
				</>
			) : (
				<p>No version is in use yet.</p>
			)}
			<div className="flex flex-wrap gap-2">
				{onCode && (
					<Button variant="outline" size="sm" onClick={onCode}>
						View code
					</Button>
				)}
				{onTrace && (
					<Button variant="outline" size="sm" onClick={onTrace}>
						View trace
					</Button>
				)}
				{previous && (
					<Button variant="outline" size="sm" disabled={disabled} onClick={onToggle}>
						{goingBack ? "Cancel return" : `Go back to ${previous.title}`}
					</Button>
				)}
				{onReviewDeclined && (
					<Button size="sm" variant="outline" disabled={disabled} onClick={onReviewDeclined}>
						Review declined update
					</Button>
				)}
			</div>
		</Section>
	);
}

interface Edit {
	base: string;
	versionId?: string;
	text: string;
}
function Instructions({
	standard,
	edit,
	setEdit,
	disabled,
	pending,
}: Pick<WorkflowSetup, "standard" | "pending"> & {
	edit?: Edit;
	setEdit: (next: Edit | undefined) => void;
	disabled: boolean;
}) {
	const instructions = edit?.text ?? standard?.instructions ?? "";
	const dirty = edit !== undefined;
	const changed =
		dirty &&
		standard !== undefined &&
		(edit.base !== standard.instructions || edit.versionId !== standard.versionId);
	return (
		<>
			<Field>
				<FieldLabel>What to look for</FieldLabel>
				{standard?.replaces === "script" && (
					<FieldDescription>
						Save these instructions to use Standard instead of the old script, or import a practice
						folder that contains a workflow.
					</FieldDescription>
				)}
				{standard?.replaces === "package" && (
					<FieldDescription>
						Saving these instructions switches the draft to Standard and removes its workflow
						package.
					</FieldDescription>
				)}
				<Textarea
					value={instructions}
					disabled={pending || !standard}
					onChange={(event) =>
						setEdit(
							!standard || event.target.value === standard.instructions
								? undefined
								: {
										base: edit?.base ?? standard.instructions,
										versionId: edit?.versionId ?? standard.versionId,
										text: event.target.value,
									},
						)
					}
				/>
			</Field>
			{changed && (
				<div className="space-y-2">
					<p>The saved version changed. Compare its instructions with your edits above.</p>
					<p className="whitespace-pre-wrap">{standard.instructions}</p>
					<Button
						variant="outline"
						size="sm"
						disabled={disabled || !instructions.trim()}
						onClick={() => standard.onSave(instructions)}
					>
						Save my edits over this version
					</Button>
				</div>
			)}
			{dirty && (
				<p>
					{standard
						? "Save or discard your edits before you import files, test, publish or use a version."
						: "This version has no instructions to edit. Keep your text elsewhere before you discard it."}
				</p>
			)}
			<div className="flex flex-wrap gap-2">
				{standard && (
					<Button
						size="sm"
						disabled={disabled || changed || (!dirty && !standard.replaces) || !instructions.trim()}
						onClick={() => standard.onSave(instructions)}
					>
						Save draft
					</Button>
				)}
				{dirty && (
					<Button size="sm" disabled={pending} variant="outline" onClick={() => setEdit(undefined)}>
						Discard edits
					</Button>
				)}
			</div>
		</>
	);
}

function PackageDrafts({
	choices,
	shared: practices,
	onImport,
	disabled,
}: Pick<WorkflowSetup, "choices" | "shared" | "onImport"> & { disabled: boolean }) {
	const shared = practices ?? [];
	const [chosen, setChosen] = useState<Shared[]>([]);
	const selected = chosen.filter((pin) =>
		shared.some(
			(row) =>
				row.practiceSlug === pin.practiceSlug && row.expectedVersionId === pin.expectedVersionId,
		),
	);
	return (
		<>
			{shared.length > 0 && (
				<Section
					level={4}
					size="sm"
					title="Other practices that share this workflow"
					description="When you choose or import a package, also save a draft for the practices you select. Each keeps its own instructions."
				>
					{shared.map(({ practiceSlug, expectedVersionId, name }) => (
						<Field key={practiceSlug} orientation="horizontal">
							<Checkbox
								disabled={disabled}
								checked={selected.some((row) => row.practiceSlug === practiceSlug)}
								onCheckedChange={(check) =>
									setChosen(
										check
											? [...selected, { practiceSlug, expectedVersionId }]
											: selected.filter((row) => row.practiceSlug !== practiceSlug),
									)
								}
							/>
							<FieldLabel>Save a draft for {name}</FieldLabel>
						</Field>
					))}
				</Section>
			)}
			{choices?.map((choice) => (
				<Button
					key={choice.id}
					variant="outline"
					size="sm"
					disabled={disabled}
					onClick={() => choice.onSave(selected)}
				>
					Save draft with {choice.title}
				</Button>
			))}
			<WorkspacePracticeFolder
				disabled={disabled}
				onImport={(folder) => onImport(folder, selected)}
			/>
		</>
	);
}
