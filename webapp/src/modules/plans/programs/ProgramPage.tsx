import { type ReactNode, useId, useState } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";

import type { Program, ProgramDocument, ProgramVersionSummary } from "@/api/types.gen";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { FormErrorSummary } from "@/components/patterns/forms/FormErrorSummary";
import { useUnsavedChanges } from "@/components/patterns/forms/use-unsaved-changes";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { formatDate } from "@/lib/dates";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

import { listProblems, type PlacedProblems, placeProblems } from "./program-problems";
import { PROGRAM_STATUS_DEFS, PROGRAM_WITHOUT_NAME } from "./program-words";
import { ProgramDraftForm } from "./ProgramDraftForm";
import { ProgramTimelines, type ProgramTimelinesState } from "./ProgramTimelines";
import { useProgramDraft } from "./use-program-draft";

/** The write that is on its way. While one is, no other write of the program can start. */
export type ProgramWrite = "save" | "publish" | "withdraw" | "delete";

export interface ProgramReady {
	program: Program;
	preview: ProgramTimelinesState;
	versions: PanelState<{ versions: readonly ProgramVersionSummary[] }>;
	pendingWrite?: ProgramWrite;
	/** The last save was refused, because the program had changed. `program` holds its state now. */
	saveWasStale: boolean;
	/** Why the last save did not go through, for any other reason. */
	saveError?: unknown;
	onSave: (draft: ProgramDocument) => void;
	/** The admin gave up the unsaved changes, and with them how the last save ended. */
	onDiscard: () => void;
	onPublish: () => void;
	onWithdraw: () => void;
	/** Deletes the program as the confirmation showed it. Settles once the program is gone and the page left, or with the refusal. */
	onDelete: (revision: number) => Promise<unknown>;
	onChangeAudience: () => void;
	onChangeContact: () => void;
	onReadVersion: (version: number) => void;
}

export interface ProgramPageProps {
	/** The way back to the list. */
	back: ReactNode;
	state: PanelState<ProgramReady>;
}

/** One program, for a workspace admin: prepare it, preview it, choose its people and publish it. */
export function ProgramPage({ back, state }: ProgramPageProps) {
	if (state.status === "ready") {
		const { status: _status, ...ready } = state;
		return <ProgramEditor key={state.program.id} back={back} {...ready} />;
	}
	return (
		<PageLayout width="focused">
			<PageHeader back={back} title="Program" />
			{state.status === "loading" ? (
				<LoadingRegion role="region" label="Loading the program">
					<div className="space-y-6">
						<Skeleton className="h-48 w-full" />
						<Skeleton className="h-32 w-full" />
					</div>
				</LoadingRegion>
			) : (
				<QueryErrorAlert
					title="We could not load the program"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
		</PageLayout>
	);
}

function ProgramEditor({
	back,
	program,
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
}: ProgramReady & { back: ReactNode }) {
	const id = useId();
	const draft = useProgramDraft(program.draft);
	const problems = placeProblems(program.problems, draft.saved, draft.form);
	const guard = useUnsavedChanges({ isDirty: draft.changed });
	const [deleting, setDeleting] = useState<Program | null>(null);
	return (
		<PageLayout width="focused">
			{guard.dialog}
			<PageHeader
				back={back}
				title={hasText(program.draft.name) ? program.draft.name : PROGRAM_WITHOUT_NAME}
				description={stateText(program)}
				status={<StatusBadge def={definitionFor(PROGRAM_STATUS_DEFS, program.status)} />}
			/>
			<ProgramDraftForm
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
			<Section title="Preview">
				<ProgramTimelines saved={draft.saved} state={preview} outdated={draft.changed} />
			</Section>
			<Section
				title="Who the program is for"
				description="Changes to who can see this program take effect immediately."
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
				<ProgramPeople program={program} />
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
						{program.contact === undefined ? "Choose person" : "Change person"}
					</Button>
				}
			>
				<p data-agent-hidden className="text-sm wrap-anywhere">
					{program.contact?.name ?? "No contact selected."}
				</p>
			</Section>
			<PublishSection
				id={id}
				program={program}
				problems={{ ...problems, fields: listProblems(problems.fields, draft.form) }}
				changed={draft.changed}
				pendingWrite={pendingWrite}
				onPublish={onPublish}
				onWithdraw={onWithdraw}
			/>
			<Section title="Published versions">
				<ProgramVersions program={program} state={versions} onReadVersion={onReadVersion} />
			</Section>
			<Section
				title="Delete this program"
				description="This also deletes what each member marked, moved or left out."
			>
				<Button
					variant="destructive-outline"
					// A deleted program does not come back, so page tools cannot reach it (ADR 0170 decision 4).
					data-agent-hidden
					pending={pendingWrite === "delete"}
					disabled={pendingWrite !== undefined}
					focusableWhenDisabled
					onClick={() => setDeleting(program)}
				>
					{pendingWrite === "delete" ? "Deleting…" : "Delete program"}
				</Button>
			</Section>
			<ConfirmDialog
				agentHidden
				subject={deleting}
				title={({ draft: { name } }) =>
					hasText(name) ? `Delete program “${name}”?` : "Delete this program?"
				}
				description={
					program.status === "PUBLISHED"
						? "This immediately deletes all versions, the draft, the member list and what members marked, moved or left out. You cannot undo this. Withdraw the program to hide it without losing this data."
						: "This deletes all versions, the draft, the member list and what members marked, moved or left out. You cannot undo this."
				}
				confirmLabel="Delete program"
				onConfirm={({ revision }) => guard.track(onDelete(revision))}
				onClose={() => setDeleting(null)}
			/>
		</PageLayout>
	);
}

/** Where the program stands, and whether the draft went further since. */
function stateText({ status, publishedVersion, unpublishedChanges }: Program): string {
	if (status === "DRAFT") {
		return "This program was never published.";
	}
	if (status === "WITHDRAWN" || publishedVersion == null) {
		return unpublishedChanges
			? "Members cannot see this program. The draft has unpublished changes."
			: "Members cannot see this program until you publish it again.";
	}
	return unpublishedChanges
		? `Version ${publishedVersion} is published. The draft has changes that are not published.`
		: `Version ${publishedVersion} is published.`;
}

function ProgramPeople({ program: { audience, people } }: { program: Program }) {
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

/** Why the program cannot be published now, or nothing. */
function publishBlock(program: Program, changed: boolean): string | undefined {
	if (changed) {
		return "Save the draft first.";
	}
	if (program.problems.length > 0) {
		return "Fix the problems of the draft first.";
	}
	if (program.audience === "NAMED_PEOPLE" && program.people.length === 0) {
		return "Name at least one person first, or choose the whole workspace.";
	}
	return undefined;
}

function PublishSection({
	id,
	program,
	problems,
	changed,
	pendingWrite,
	onPublish,
	onWithdraw,
}: {
	id: string;
	program: Program;
	problems: { fields: ReturnType<typeof listProblems>; other: PlacedProblems["other"] };
	changed: boolean;
	pendingWrite: ProgramWrite | undefined;
	onPublish: () => void;
	onWithdraw: () => void;
}) {
	const { status, unpublishedChanges } = program;
	const published = status === "PUBLISHED";
	const block = publishBlock(program, changed);
	const sectionId = `${id}-publish`;
	const publishRef = useFocusOnLeave(sectionId);
	const withdrawRef = useFocusOnLeave(sectionId);
	const label = {
		DRAFT: "Publish program",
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
				errors={problems.fields.map(({ field, message }) => ({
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
				Hephaestus does not notify members when you publish. They can open the program under{" "}
				<strong>{PAGE_LABELS["your-programs"]}</strong>. What they mark, move or leave out stays
				private.
			</p>
			{published && (
				<p className="max-w-2xl text-sm">
					{unpublishedChanges
						? "Withdrawing hides the program. Publishing again shares the latest draft, including your changes."
						: "Withdrawing hides the program until you publish it again."}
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
						data-agent-confirm="Hides the program from members until you publish it again."
						onClick={onWithdraw}
					>
						{pendingWrite === "withdraw" ? "Withdrawing…" : "Withdraw program"}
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

function ProgramVersions({
	program,
	state,
	onReadVersion,
}: {
	program: Program;
	state: ProgramReady["versions"];
	onReadVersion: (version: number) => void;
}) {
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading published versions">
				<Skeleton className="h-10 w-full" />
			</LoadingRegion>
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
			{state.versions.map(({ number, publishedAt, author }) => (
				<li key={number} className="flex flex-wrap items-center justify-between gap-2 px-4 py-2">
					<p className="text-sm">
						Version {number}, first published on {formatDate(publishedAt)}
						{author !== undefined && <span data-agent-hidden>, written by {author.name}</span>}
						{program.status === "PUBLISHED" &&
							program.publishedVersion === number &&
							" (published now)"}
					</p>
					<Button variant="outline" size="sm" onClick={() => onReadVersion(number)}>
						Read version {number}
					</Button>
				</li>
			))}
		</ul>
	);
}
