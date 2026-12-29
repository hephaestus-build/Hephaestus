import { EllipsisIcon, Trash2Icon } from "lucide-react";
import { type ReactNode, useId, useState } from "react";
import {
	DropdownMenu,
	DropdownMenuTrigger,
	DropdownMenuContent,
	DropdownMenuItem,
} from "@/components/ui/dropdown-menu";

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
import {
	Timeline,
	TimelineItem,
	TimelineTime,
	TimelineTitle,
	TimelineDescription,
	TimelineMarker,
	TimelineConnector,
} from "@/components/ui/timeline";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { useNow } from "@/hooks/use-now";
import { useUnsavedChanges } from "@/hooks/use-unsaved-changes";
import { formatCalendarDate, formatUtcDayRange, timeZoneLabel, formatDate } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";
import type { PlanForm } from "./plan-form";

import { type PlacedProblems, placeProblems } from "./plan-problems";
import { daysText, momentText, planDay, PLAN_STATUS_DEFS, PLAN_WITHOUT_NAME } from "./plan-words";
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
}

/** One Mentoring Plan, for a workspace admin: prepare it, preview it, choose its people and publish it. */
export function MentoringPlanPage({ back, state }: MentoringPlanPageProps) {
	if (state.status === "ready") {
		const { status: _status, ...ready } = state;
		return <PlanEditor key={state.plan.id} back={back} {...ready} />;
	}
	return (
		<PageLayout width="focused">
			<PageHeader back={back} title="Mentoring plan" />
			{state.status === "loading" ? (
				<div role="region" aria-label="Loading plan…" aria-busy="true" className="space-y-6">
					<Skeleton className="h-48 w-full" />
					<Skeleton className="h-32 w-full" />
				</div>
			) : (
				<QueryErrorAlert
					title="Couldn’t load the plan"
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
}: MentoringPlanReady & { back: ReactNode }) {
	const id = useId();
	const draft = usePlanDraft(plan.draft);
	const problems = placeProblems(plan.problems, draft.saved, draft.form);
	const guard = useUnsavedChanges({ isDirty: draft.changed });
	const [editing, setEditing] = useState(plan.status === "DRAFT");
	const showForm = editing || plan.problems.length > 0;
	const [deleting, setDeleting] = useState<MentoringPlan | null>(null);
	return (
		<PageLayout>
			{guard.dialog}
			<PageHeader
				back={back}
				headingId="plan-title"
				actions={
					<div className="flex items-center gap-2">
						{plan.problems.length === 0 && (
							<Button
								variant="outline"
								disabled={draft.changed || pendingWrite !== undefined}
								onClick={() => setEditing(!editing)}
							>
								{editing ? "View schedule" : "Edit"}
							</Button>
						)}
						<DropdownMenu>
							<DropdownMenuTrigger
								disabled={pendingWrite !== undefined}
								render={
									<Button
										variant="ghost"
										size="icon"
										aria-label="More plan actions"
										pending={pendingWrite === "withdraw" || pendingWrite === "delete"}
									/>
								}
							>
								<EllipsisIcon aria-hidden />
							</DropdownMenuTrigger>
							<DropdownMenuContent align="end">
								{plan.status === "PUBLISHED" && (
									<DropdownMenuItem
										disabled={pendingWrite !== undefined}
										data-agent-confirm="Hides the plan from members until you publish it again."
										onSelect={onWithdraw}
									>
										Withdraw plan
									</DropdownMenuItem>
								)}
								{/* A deleted plan does not come back, so page tools cannot reach it (ADR 0170 decision 4). */}
								<DropdownMenuItem
									variant="destructive"
									data-agent-hidden
									disabled={pendingWrite !== undefined}
									onSelect={() => setDeleting(plan)}
								>
									<Trash2Icon aria-hidden />
									Delete plan
								</DropdownMenuItem>
							</DropdownMenuContent>
						</DropdownMenu>
					</div>
				}
				title={hasText(plan.draft.name) ? plan.draft.name : PLAN_WITHOUT_NAME}
			/>

			<div className="grid items-start gap-8 lg:grid-cols-[minmax(0,1fr)_20rem] lg:gap-12">
				<div className="min-w-0 space-y-8">
					{!showForm && (
						<Section title={plan.unpublishedChanges ? "Draft schedule" : "Schedule"}>
							<PlanSchedule saved={draft.saved} />
						</Section>
					)}
					{showForm && (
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

					<Section title="Message preview">
						<PlanPreview saved={draft.saved} state={preview} outdated={draft.changed} />
					</Section>
				</div>
				<aside className="min-w-0 space-y-6 lg:border-s lg:ps-6" aria-label="Plan details">
					<PublishSection
						id={id}
						plan={plan}
						problems={problems}
						changed={draft.changed}
						pendingWrite={pendingWrite}
						onPublish={onPublish}
					/>
					<Section
						title="Plan audience"
						size="label"
						actions={
							<Button
								variant="link"
								size="inline"
								className="text-sm"
								data-agent-hidden
								disabled={pendingWrite !== undefined}
								focusableWhenDisabled
								onClick={onChangeAudience}
							>
								Edit audience
							</Button>
						}
					>
						<PlanPeople plan={plan} />
					</Section>
					<Section
						title="Plan contact"
						size="label"
						actions={
							<Button
								variant="link"
								size="inline"
								className="text-sm"
								data-agent-hidden
								disabled={pendingWrite !== undefined}
								focusableWhenDisabled
								onClick={onChangeContact}
							>
								{plan.contact === undefined ? "Choose contact" : "Change contact"}
							</Button>
						}
					>
						<p data-agent-hidden className="text-sm wrap-anywhere">
							{plan.contact?.name ?? "No contact selected"}
						</p>
					</Section>
					<Section title="Published versions" size="label">
						<PlanVersions state={versions} onReadVersion={onReadVersion} />
					</Section>
				</aside>
			</div>
			<ConfirmDialog
				agentHidden
				subject={deleting}
				title={({ draft: { name } }) =>
					hasText(name) ? `Delete plan “${name}”?` : "Delete this plan?"
				}
				description={
					plan.status === "PUBLISHED"
						? "This permanently deletes all versions, the draft, the member list and each member’s progress and dates. To hide the plan and keep this data, withdraw it instead."
						: "This permanently deletes all versions, the draft, the member list and each member’s progress and dates. You can’t undo this."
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
			? "Members can’t see this plan. The draft has unpublished changes."
			: "Members can’t see this plan until you publish it again.";
	}
	return unpublishedChanges
		? `Version ${publishedVersion} is published. The draft has unpublished changes.`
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
		<div>
			<ul
				data-agent-hidden
				aria-label="Selected members"
				className="flex flex-wrap gap-x-4 gap-y-1"
			>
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
		return "Fix the problems in the draft first.";
	}
	if (plan.audience === "NAMED_PEOPLE" && plan.people.length === 0) {
		return "Select at least one member or choose the whole workspace.";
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
}: {
	id: string;
	plan: MentoringPlan;
	problems: PlacedProblems;
	changed: boolean;
	pendingWrite: PlanWrite | undefined;
	onPublish: () => void;
}) {
	const { status, unpublishedChanges } = plan;
	const published = status === "PUBLISHED";
	const block = publishBlock(plan, changed);
	const sectionId = `${id}-publish`;
	const publishRef = useFocusOnLeave(sectionId);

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
			title="Status"
			size="label"
			actions={<StatusBadge def={definitionFor(PLAN_STATUS_DEFS, plan.status)} />}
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
			<div className="space-y-1 text-sm">
				<p>{stateText(plan)}</p>
				<p className="text-muted-foreground">Plans do not send messages yet.</p>
			</div>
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
	state,
	onReadVersion,
}: {
	state: MentoringPlanReady["versions"];
	onReadVersion: (version: number) => void;
}) {
	if (state.status === "loading") {
		return (
			<Skeleton role="status" aria-label="Loading published versions…" className="h-10 w-full" />
		);
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				title="Couldn’t load the published versions"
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
				No published versions yet. Each time you publish changes, Hephaestus saves a version here.
			</p>
		);
	}
	return (
		<ul className="space-y-2 text-sm">
			{state.versions.map(({ number, publishedAt }) => (
				<li key={number} className="flex flex-wrap items-center justify-between gap-1">
					<Button
						variant="link"
						size="inline"
						onClick={() => onReadVersion(number)}
						aria-label={`Read version ${number}`}
					>
						Version {number}
					</Button>
					<span className="text-xs text-muted-foreground">{formatDate(publishedAt)}</span>
				</li>
			))}
		</ul>
	);
}

function PlanSchedule({ saved }: { saved: PlanForm }) {
	const today = planDay(useNow(), saved.timeZone);
	const fixed = saved.milestones.filter((m) => m.when === "DATE");
	const relative = saved.milestones.filter((m) => m.when === "AFTER_JOINING");
	const days = [...new Set([today, ...fixed.map((m) => m.date)])].sort();
	const help = (key: string) =>
		saved.moments
			.filter((moment) => (moment.type === "WEEKLY" ? key === "" : moment.milestone === key))
			.map((moment) => (
				<p className="text-sm wrap-anywhere" key={moment.id}>
					<span className="text-muted-foreground">{momentText(moment, saved.milestones)}</span>
					<br />
					{moment.help}
				</p>
			));
	return (
		<>
			<p className="text-sm whitespace-pre-line">{saved.goal}</p>
			<div className="flex flex-wrap gap-x-4 text-sm text-muted-foreground">
				<span>{formatUtcDayRange(new Date(saved.startsOn), new Date(saved.endsOn))}</span>
				<span>{timeZoneLabel(saved.timeZone)}</span>
			</div>
			{fixed.length > 0 && (
				<Timeline aria-label="Scheduled dates">
					{days.map((day) => (
						<TimelineItem key={day} status={day === today ? "current" : undefined}>
							<TimelineMarker />
							<TimelineConnector />
							<TimelineTitle>
								{day === today ? "Today" : formatCalendarDate(new Date(day))}
							</TimelineTitle>
							{day === today && (
								<TimelineTime dateTime={day}>{formatCalendarDate(new Date(day))}</TimelineTime>
							)}
							{fixed
								.filter((m) => m.date === day)
								.map((m) => (
									<TimelineDescription key={m.id} render={<div />}>
										<strong className="font-medium text-foreground">{m.name}</strong>
										{help(m.key)}
									</TimelineDescription>
								))}
						</TimelineItem>
					))}
				</Timeline>
			)}
			{relative.length > 0 && (
				<Section level={3} size="label" title="After joining">
					{relative.map((m) => (
						<div key={m.id} className="space-y-1 text-sm">
							<strong className="font-medium">{m.name}</strong>
							<p className="text-muted-foreground">
								{daysText(m.daysAfterJoining ?? 0)} after joining
							</p>
							{help(m.key)}
						</div>
					))}
				</Section>
			)}
			{saved.moments.some((moment) => moment.type === "WEEKLY") && (
				<Section level={3} size="label" title="Every week">
					{help("")}
				</Section>
			)}
		</>
	);
}
