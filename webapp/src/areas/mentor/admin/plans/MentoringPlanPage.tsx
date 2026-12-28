import { type ReactNode, useId, useState } from "react";
import { PAGE_LABELS } from "@/lib/navigation-labels";

import type {
	MentoringPlan,
	MentoringPlanDocument,
	MentoringPlanVersionSummary,
} from "@/api/types.gen";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { FormErrorSummary } from "@/components/patterns/forms/FormErrorSummary";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { useUnsavedChanges } from "@/hooks/use-unsaved-changes";
import { formatDate } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

import { type PlacedProblems, placeProblems } from "./plan-problems";
import { PLAN_STATUS_DEFS, PLAN_WITHOUT_NAME } from "./plan-words";
import { PlanDraftForm } from "./PlanDraftForm";
import { PlanPreview, type PlanPreviewState } from "./PlanPreview";
import { usePlanDraft } from "./use-plan-draft";

/** The write that is on its way. While one is, no other write of the plan can start. */
export type PlanWrite = "save" | "publish" | "withdraw" | "delete";

export interface MentoringPlanReady {
	plan: MentoringPlan;
	preview: PlanPreviewState;
	versions: PanelState<{ versions: readonly MentoringPlanVersionSummary[] }>;
	pendingWrite?: PlanWrite;
	/** The last save was refused, because the plan had changed. `plan` holds its state now. */
	saveWasStale: boolean;
	/** Why the last save did not go through, for any other reason. */
	saveError?: unknown;
	onSave: (draft: MentoringPlanDocument) => void;
	/** The admin gave up the unsaved changes, and with them how the last save ended. */
	onDiscard: () => void;
	onPublish: () => void;
	onWithdraw: () => void;
	/** Deletes the plan as the confirmation showed it. Settles once the plan is gone and the page left, or with the refusal. */
	onDelete: (revision: number) => Promise<unknown>;
	onChangeAudience: () => void;
	onChangeContact: () => void;
	onReadVersion: (version: number) => void;
}

export interface MentoringPlanPageProps {
	/** The way back to the list. */
	back: ReactNode;
	state: PanelState<MentoringPlanReady>;
	own?: ReactNode;
}

/** One Mentoring Plan, for a workspace admin: prepare it, preview it, choose its people and publish it. */
export function MentoringPlanPage({ back, state, own }: MentoringPlanPageProps) {
	if (state.status === "ready") {
		const { status: _status, ...ready } = state;
		return <PlanEditor key={state.plan.id} back={back} own={own} {...ready} />;
	}
	return (
		<PageLayout width="focused">
			<PageHeader back={back} title="Mentoring plan" />
			{state.status === "loading" ? (
				<div role="region" aria-label="Loading the plan" aria-busy="true" className="space-y-6">
					<Skeleton className="h-48 w-full" />
					<Skeleton className="h-32 w-full" />
				</div>
			) : (
				<QueryErrorAlert
					title="We could not load the plan"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
		</PageLayout>
	);
}

function PlanEditor({
	back,
	own,
	plan,
	preview,
	versions,
	pendingWrite,
	saveWasStale,
	saveError,
	onSave,
	onDiscard,
	onPublish,
	onWithdraw,
	onDelete,
	onChangeAudience,
	onChangeContact,
	onReadVersion,
}: MentoringPlanReady & { back: ReactNode; own?: ReactNode }) {
	const id = useId();
	const draft = usePlanDraft(plan.draft);
	const problems = placeProblems(plan.problems, draft.saved, draft.form);
	const guard = useUnsavedChanges({ isDirty: draft.changed });
	const [editing, setEditing] = useState(plan.status === "DRAFT");
	const [deleting, setDeleting] = useState<MentoringPlan | null>(null);
	return (
		<PageLayout width="focused">
			{guard.dialog}
			<PageHeader
				back={back}
				headingId="plan-title"
				actions={
					editing ? undefined : (
						<Button variant="outline" onClick={() => setEditing(true)}>
							Edit
						</Button>
					)
				}
				title={hasText(plan.draft.name) ? plan.draft.name : PLAN_WITHOUT_NAME}
				description={stateText(plan)}
				status={<StatusBadge def={definitionFor(PLAN_STATUS_DEFS, plan.status)} />}
			/>
			{own}
			{!editing && (
				<Section title="Plan">
					<p className="text-sm whitespace-pre-line">{plan.draft.goal}</p>
					<ul className="list-disc space-y-1 ps-4 text-sm">
						{plan.draft.milestones?.map((milestone) => (
							<li key={milestone.key}>{milestone.name}</li>
						))}
					</ul>
				</Section>
			)}
			{editing && (
				<PlanDraftForm
					id={id}
					form={draft.form}
					problems={problems.fields}
					changed={draft.changed}
					changedElsewhere={draft.changed && (draft.changedElsewhere || saveWasStale)}
					pending={pendingWrite === "save"}
					disabled={pendingWrite !== undefined && pendingWrite !== "save"}
					saveError={saveError}
					onEdit={draft.edit}
					onSave={() => onSave(draft.send())}
					onDiscard={() => {
						draft.discard();
						onDiscard();
					}}
				/>
			)}
			<Section title="Moments" description="Hephaestus sends no messages about plans yet.">
				<PlanPreview saved={draft.saved} state={preview} outdated={draft.changed} />
			</Section>
			<Section
				title="Who the plan is for"
				description="Changes to who can see this plan take effect immediately."
				actions={
					<Button
						variant="outline"
						data-agent-hidden
						disabled={pendingWrite !== undefined}
						focusableWhenDisabled
						onClick={onChangeAudience}
					>
						Change people
					</Button>
				}
			>
				<PlanPeople plan={plan} />
			</Section>
			<Section
				title="Person to ask"
				description="Everyone with access sees the contact’s name. Changes take effect immediately."
				actions={
					<Button
						variant="outline"
						data-agent-hidden
						disabled={pendingWrite !== undefined}
						focusableWhenDisabled
						onClick={onChangeContact}
					>
						{plan.contact === undefined ? "Choose person" : "Change person"}
					</Button>
				}
			>
				<p data-agent-hidden className="text-sm wrap-anywhere">
					{plan.contact?.name ?? "No contact selected."}
				</p>
			</Section>
			<PublishSection
				id={id}
				plan={plan}
				problems={problems}
				changed={draft.changed}
				pendingWrite={pendingWrite}
				onPublish={onPublish}
				onWithdraw={onWithdraw}
			/>
			<Section title="Published versions">
				<PlanVersions plan={plan} state={versions} onReadVersion={onReadVersion} />
			</Section>
			<Section
				title="Delete this plan"
				description="Deleting a plan also deletes each member’s progress."
			>
				<Button
					variant="destructive-outline"
					// A deleted plan does not come back, so page tools cannot reach it (ADR 0170 decision 4).
					data-agent-hidden
					pending={pendingWrite === "delete"}
					disabled={pendingWrite !== undefined}
					focusableWhenDisabled
					onClick={() => setDeleting(plan)}
				>
					{pendingWrite === "delete" ? "Deleting…" : "Delete plan"}
				</Button>
			</Section>
			<ConfirmDialog
				agentHidden
				subject={deleting}
				title={({ draft: { name } }) =>
					hasText(name) ? `Delete plan “${name}”?` : "Delete this plan?"
				}
				description={
					plan.status === "PUBLISHED"
						? "This immediately deletes all versions, the draft, the member list and personal progress and dates. You cannot undo this. Withdraw the plan to hide it without losing this data."
						: "This deletes all versions, the draft, the member list and personal progress and dates. You cannot undo this."
				}
				confirmLabel="Delete plan"
				onConfirm={({ revision }) => guard.track(onDelete(revision))}
				onClose={() => setDeleting(null)}
			/>
		</PageLayout>
	);
}

/** Where the plan stands, and whether the draft went further since. */
function stateText({ status, publishedVersion, unpublishedChanges }: MentoringPlan): string {
	if (status === "DRAFT") {
		return "This plan was never published.";
	}
	if (status === "WITHDRAWN" || publishedVersion == null) {
		return unpublishedChanges
			? "Members cannot see this plan. The draft has unpublished changes."
			: "Members cannot see this plan until you publish it again.";
	}
	return unpublishedChanges
		? `Version ${publishedVersion} is published. The draft has changes that are not published.`
		: `Version ${publishedVersion} is published.`;
}

function PlanPeople({ plan: { audience, people } }: { plan: MentoringPlan }) {
	if (audience === "WORKSPACE") {
		return <p className="text-sm">Everyone in this workspace, including future members.</p>;
	}
	if (people.length === 0) {
		return <p className="text-sm">No members selected.</p>;
	}
	return (
		<div className="space-y-2">
			<p className="text-sm">
				{people.length === 1 ? "1 named person:" : `${people.length} named people:`}
			</p>
			<ul data-agent-hidden aria-label="Named people" className="flex flex-wrap gap-x-4 gap-y-1">
				{people.map((person) => (
					<li key={person.accountId} className="text-sm wrap-anywhere">
						{person.name}
					</li>
				))}
			</ul>
		</div>
	);
}

/** Why the plan cannot be published now, or nothing. */
function publishBlock(plan: MentoringPlan, changed: boolean): string | undefined {
	if (changed) {
		return "Save the draft first.";
	}
	if (plan.problems.length > 0) {
		return "Fix the problems of the draft first.";
	}
	if (plan.audience === "NAMED_PEOPLE" && plan.people.length === 0) {
		return "Name at least one person first, or choose the whole workspace.";
	}
	return undefined;
}

function PublishSection({
	id,
	plan,
	problems,
	changed,
	pendingWrite,
	onPublish,
	onWithdraw,
}: {
	id: string;
	plan: MentoringPlan;
	problems: PlacedProblems;
	changed: boolean;
	pendingWrite: PlanWrite | undefined;
	onPublish: () => void;
	onWithdraw: () => void;
}) {
	const { status, unpublishedChanges } = plan;
	const published = status === "PUBLISHED";
	const block = publishBlock(plan, changed);
	const sectionId = `${id}-publish`;
	const publishRef = useFocusOnLeave(sectionId);
	const withdrawRef = useFocusOnLeave(sectionId);
	const label = {
		DRAFT: "Publish plan",
		PUBLISHED: "Publish changes",
		WITHDRAWN: "Publish again",
	}[status];
	return (
		<Section
			id={sectionId}
			tabIndex={-1}
			className="focus-visible:outline-hidden"
			title={published ? "Publish or withdraw" : "Publish"}
		>
			<FormErrorSummary
				errors={[...problems.fields].map(([field, message]) => ({
					fieldId: `${id}-${field}`,
					message,
				}))}
			/>
			{problems.other.length > 0 && (
				<Alert variant="destructive">
					<AlertTitle>Check the draft before publishing</AlertTitle>
					<AlertDescription>
						<ul className="list-inside list-disc">
							{problems.other.map((message, index) => (
								<li key={index}>{message}</li>
							))}
						</ul>
					</AlertDescription>
				</Alert>
			)}
			<p className="max-w-2xl text-sm">
				Hephaestus does not notify members when you publish. They can open the plan under{" "}
				<strong>{PAGE_LABELS["your-mentoring-plans"]}</strong>. Their progress and date changes stay
				private.
			</p>
			{published && (
				<p className="max-w-2xl text-sm">
					{unpublishedChanges
						? "Withdrawing hides the plan. Publishing again shares the latest draft, including your changes."
						: "Withdrawing hides the plan until you publish it again."}
				</p>
			)}
			<div className="flex flex-wrap items-center gap-3">
				{(!published || unpublishedChanges || changed) && (
					<Button
						ref={publishRef}
						pending={pendingWrite === "publish"}
						disabled={block !== undefined || pendingWrite !== undefined}
						focusableWhenDisabled
						aria-describedby={block === undefined ? undefined : `${id}-publish-block`}
						data-agent-confirm="Publishes the saved draft without notifying members."
						onClick={onPublish}
					>
						{pendingWrite === "publish" ? "Publishing…" : label}
					</Button>
				)}
				{published && (
					<Button
						ref={withdrawRef}
						variant="outline"
						pending={pendingWrite === "withdraw"}
						disabled={pendingWrite !== undefined}
						focusableWhenDisabled
						data-agent-confirm="Hides the plan from members until you publish it again."
						onClick={onWithdraw}
					>
						{pendingWrite === "withdraw" ? "Withdrawing…" : "Withdraw plan"}
					</Button>
				)}
				{block !== undefined && (!published || unpublishedChanges || changed) && (
					<p id={`${id}-publish-block`} className="text-sm text-muted-foreground">
						{block}
					</p>
				)}
			</div>
		</Section>
	);
}

function PlanVersions({
	plan,
	state,
	onReadVersion,
}: {
	plan: MentoringPlan;
	state: MentoringPlanReady["versions"];
	onReadVersion: (version: number) => void;
}) {
	if (state.status === "loading") {
		return (
			<Skeleton role="status" aria-label="Loading published versions" className="h-10 w-full" />
		);
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				title="We could not load the published versions"
				retrySubject="published versions"
				error={state.error}
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	if (state.versions.length === 0) {
		return (
			<p className="text-sm text-muted-foreground">
				No version yet. Each time you publish a changed draft, its version stays here to read.
			</p>
		);
	}
	return (
		<ul className="divide-y rounded-lg border">
			{state.versions.map(({ number, publishedAt }) => (
				<li key={number} className="flex flex-wrap items-center justify-between gap-2 px-4 py-2">
					<p className="text-sm">
						Version {number}, first published on {formatDate(publishedAt)}
						{plan.status === "PUBLISHED" && plan.publishedVersion === number && " (published now)"}
					</p>
					<Button variant="outline" size="sm" onClick={() => onReadVersion(number)}>
						Read version {number}
					</Button>
				</li>
			))}
		</ul>
	);
}
