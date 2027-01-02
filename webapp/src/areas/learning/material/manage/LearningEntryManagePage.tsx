import { deepEqual } from "@tanstack/react-router";
import { Library, MoreHorizontal } from "lucide-react";
import { type ReactElement, type ReactNode, useId, useState } from "react";
import { flushSync } from "react-dom";

import { figureDescriptions } from "@/areas/learning/material/admin/practice-guidance-draft";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { focusFormError, type FormError } from "@/components/patterns/forms/form-error";
import { FormErrorSummary } from "@/components/patterns/forms/FormErrorSummary";
import { useUnsavedChanges } from "@/components/patterns/forms/use-unsaved-changes";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { StickyBar } from "@/components/patterns/page/StickyBar";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import {
	Alert,
	AlertAction,
	AlertDescription,
	AlertRegion,
	AlertTitle,
} from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { accountName } from "@/domain/people/account-name";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";
import { andList, hasText } from "@/lib/text";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import { EntryCheckedBy, type EntryCheckedByProps } from "./EntryCheckedBy";
import {
	type EntryPageView,
	EntryTextEditor,
	entryTextFieldIds,
	PICTURE_PLACEHOLDER,
} from "./EntryTextEditor";
import { EntryVersionList, type EntryVersionListProps } from "./EntryVersionList";
import type {
	DraftConflict,
	DraftContent,
	EntryVersion,
	LearningRef,
	ManagedEntry,
} from "./learning-api";
import { LEARNING_STATE_DEFS, learningKindName, learningPlace } from "./learning-words";
import { type ListChange, MaterialCompetenciesDialog } from "./MaterialCompetenciesDialog";

/** The write of this entry that is on its way. */
export type EntryWrite = "SAVE" | "PUBLISH" | "DISCARD" | "COMPETENCIES" | "STATE";

/** A text for the server, with what the admin read before the first change. */
export interface EntryTextWrite {
	content: DraftContent;
	/** The draft that was open then. `null`: the entry had none, and this write starts one. */
	expectedRevision: number | null;
	/**
	 * For a write that starts a draft: the version whose text the admin changed. `null` with a draft
	 * open, and for an entry that was never published.
	 */
	currentVersion: number | null;
}

/**
 * Why the server refused a save or a publication with 409. `OTHER_VERSION`: the write was to start
 * a draft, and another version came into use since the page read the text.
 */
export type EntryConflict = DraftConflict | { reason: "OTHER_VERSION" };

export type PublishAnswer = "PUBLISHED" | "SAVED" | "REFUSED";

/** What the admin changed and what the change started from. The page holds none while it shows the server's text. */
interface TextEdit {
	revision: number | null;
	version: number | null;
	base: DraftContent;
	text: DraftContent;
}

export interface LearningEntryManagePageProps {
	/** The way back to the list. */
	back: ReactNode;
	/**
	 * `error` shows no text, so it also ends what the admin wrote. Give it only when there is nothing
	 * to show: the first read failed, or the server refused it. A later read that fails without such an
	 * answer stays `ready` with `refreshFailure` (`lastReadState`).
	 */
	state: PanelState<{
		entry: ManagedEntry;
		/** The draft if the entry has one. Otherwise the text that is published. */
		content: DraftContent;
		/** Set when the latest read failed, so `entry` and `content` are the last known ones. */
		refreshFailure?: RefreshFailure;
	}>;
	versions: EntryVersionListProps["state"];
	readingVersion: EntryVersionListProps["reading"];
	/**
	 * Not read for an entry that was never published and that nothing names: its section does not show.
	 * `null` while the API has no read of the questions: then no entry has the section.
	 */
	checkedBy: EntryCheckedByProps["state"] | null;
	workflowLink: EntryCheckedByProps["workflowLink"];
	/** Every competency of the workspace, for the choice of a practice. */
	competencies: readonly LearningRef[];
	pending: EntryWrite | null;
	/** The version that is on its way to being the one in use. */
	pendingVersion: number | null;
	/** The server refused the last save or publication, because another admin was faster. */
	conflict: EntryConflict | null;
	/**
	 * The server refused the last save or publication for what the text holds, such as HTML in the page
	 * or a picture with a script. `reason` is the server's sentence. The text stays on the screen.
	 */
	refusal: { write: "SAVE" | "PUBLISH"; reason: string } | null;
	/** A link without content to the comparison of the catalog's new text with ours. */
	releaseLink: ReactElement;
	/**
	 * Answers whether the server took the draft. On `true` the page drops the admin's text and shows
	 * what `state` holds, so answer only after `state` has the server's text.
	 */
	onSaveDraft: (write: EntryTextWrite) => Promise<boolean>;
	/**
	 * Saves the text if it has `changes`, then shows it to members. `SAVED`: the server took the draft
	 * and then refused the publication. On `PUBLISHED` and on `SAVED` the page drops the admin's text,
	 * as after `onSaveDraft`.
	 */
	onPublish: (write: EntryTextWrite & { changes: boolean }) => Promise<PublishAnswer>;
	/**
	 * Runs after the admin said yes, with the draft that the page showed when the admin asked.
	 * Answers whether the draft is gone.
	 */
	onDiscardDraft: (expectedRevision: number) => Promise<boolean>;
	/** After a conflict: saves this text over what the server has now. Answers whether it is saved. */
	onSaveOver: (content: DraftContent) => Promise<boolean>;
	/** After a conflict: reads what the server has now. On `true` the page drops the admin's text. */
	onLoadLatest: () => Promise<boolean>;
	/** Answers whether the change is saved. */
	onSetCompetencies: (material: ManagedEntry, competencies: ListChange) => Promise<boolean>;
	/** Runs at once. The host offers Undo. */
	onSetState: (entry: ManagedEntry, state: "ACTIVE" | "ARCHIVED") => void;
	/** Asks first: a deleted entry does not come back. */
	onDelete: (entry: ManagedEntry) => void;
	/**
	 * Runs at once: the version that was in use stays in the list. The entry is the one that the page
	 * showed, so the server can refuse when another version is in use by then.
	 */
	onUseVersion: (version: EntryVersion, entry: ManagedEntry) => void;
	onReadVersion: EntryVersionListProps["onRead"];
	onCloseVersion: EntryVersionListProps["onCloseReading"];
}

/**
 * Learning > Manage, one competency or practice: its text, its competencies, the questions that
 * name it, and its versions.
 *
 * An admin writes in a draft that members do not see, and publishes it as the next version. When a
 * second admin saved the same draft first, the page keeps the text and asks which one stays.
 */
export function LearningEntryManagePage({
	back,
	state,
	versions,
	readingVersion,
	checkedBy,
	workflowLink,
	pendingVersion,
	onUseVersion,
	onReadVersion,
	onCloseVersion,
	...page
}: LearningEntryManagePageProps) {
	if (state.status !== "ready") {
		return (
			<PageLayout width="focused">
				<PageHeader back={back} title="Learning" />
				{state.status === "loading" ? (
					<LoadingRegion role="region" label="Loading the text">
						<div className="space-y-6">
							<Skeleton className="h-9 w-full" />
							<Skeleton className="h-20 w-full" />
							<Skeleton className="h-72 w-full" />
						</div>
					</LoadingRegion>
				) : (
					<QueryErrorAlert
						title="We could not load this text"
						error={state.error}
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				)}
			</PageLayout>
		);
	}
	const { entry, content, refreshFailure } = state;
	return (
		<PageLayout width="focused">
			<EntryText
				key={entry.key}
				back={back}
				entry={entry}
				content={content}
				refreshFailure={refreshFailure}
				versionPending={pendingVersion !== null}
				{...page}
			/>
			{checkedBy !== null && (entry.state !== "DRAFT" || entry.namedBy.length > 0) && (
				<EntryCheckedBy entry={entry} state={checkedBy} workflowLink={workflowLink} />
			)}
			<EntryVersionList
				state={versions}
				reading={readingVersion}
				onRead={onReadVersion}
				onCloseReading={onCloseVersion}
				pendingNumber={pendingVersion}
				disabled={page.pending !== null}
				onUse={(version) => onUseVersion(version, entry)}
			/>
		</PageLayout>
	);
}

function EntryText({
	back,
	entry,
	content,
	refreshFailure,
	competencies,
	pending,
	versionPending,
	conflict,
	refusal,
	releaseLink,
	onSaveDraft,
	onPublish,
	onDiscardDraft,
	onSaveOver,
	onLoadLatest,
	onSetCompetencies,
	onSetState,
	onDelete,
}: Omit<
	LearningEntryManagePageProps,
	| "state"
	| "versions"
	| "readingVersion"
	| "checkedBy"
	| "workflowLink"
	| "pendingVersion"
	| "onUseVersion"
	| "onReadVersion"
	| "onCloseVersion"
> & {
	entry: ManagedEntry;
	content: DraftContent;
	refreshFailure: RefreshFailure | undefined;
	versionPending: boolean;
}) {
	const id = useId();
	const headingId = `${id}-heading`;
	const fieldIds = entryTextFieldIds(id);
	const [edit, setEdit] = useState<TextEdit | null>(null);
	const [view, setView] = useState<EntryPageView>("write");
	// The count remounts the summary, so a second refused press announces the same problems again.
	const [refused, setRefused] = useState(NOT_REFUSED);
	// The draft that the admin asked to discard. A refresh behind the question must not change it.
	const [discarding, setDiscarding] = useState<number | null>(null);
	const [loadingLatest, setLoadingLatest] = useState(false);
	const [choosing, setChoosing] = useState(false);
	// Each of these buttons leaves the page when its write succeeds.
	const keepFocusAfterSaveOver = useFocusOnLeave(headingId);
	const keepFocusAfterLoad = useFocusOnLeave(headingId);
	const keepFocusAfterDiscard = useFocusOnLeave(headingId);

	const shown = edit?.text ?? content;
	const isDirty = edit !== null;
	// A refresh can bring a newer draft or another version while the admin writes. The text belongs
	// to what the admin read, so the server can refuse it instead of replacing the newer one.
	const read = edit ?? { revision: entry.draft?.revision ?? null, version: entry.currentVersion };
	const readRevision = read.revision;
	const busy = pending !== null || versionPending || loadingLatest;
	const unsavedChanges = useUnsavedChanges({
		isDirty,
		// The default says "Your draft": here a draft is what the server already holds.
		description: "The changes that you did not save will be lost if you leave.",
	});
	const isCompetency = entry.kind === "COMPETENCY";

	const change = (text: DraftContent) => {
		const from = edit ?? { ...read, base: content };
		setEdit(deepEqual(text, from.base) ? null : { ...from, text });
	};
	// The admin's text goes only when the server has answered: then the page shows the server's text.
	const settle = async (answer: Promise<boolean>) => {
		const sent = edit;
		if (await answer) {
			setEdit((current) => (current === sent ? null : current));
			setRefused(NOT_REFUSED);
		}
	};

	// A draft holds unfinished work, so it needs only its name. A publication needs the whole text.
	const toPublish = publishProblems(shown, isCompetency, fieldIds, () => setView("write"));
	const toSave = toPublish.filter(({ fieldId }) => fieldId === fieldIds.name);
	const problemsOf = { save: toSave, publish: toPublish };
	const shownProblems = refused.count > 0 ? problemsOf[refused.write] : [];
	const problemOf = (fieldId: string) =>
		shownProblems.find((problem) => problem.fieldId === fieldId)?.message;

	const send = (kind: "save" | "publish", write: () => Promise<boolean>) => {
		const [first] = problemsOf[kind];
		if (first) {
			// The summary mounts above the field, so it is in the page before the field scrolls into view.
			flushSync(() => setRefused(({ count }) => ({ count: count + 1, write: kind })));
			focusFormError(first);
			return;
		}
		void settle(write());
	};
	const written = {
		content: shown,
		expectedRevision: readRevision,
		currentVersion: readRevision === null ? read.version : null,
	};
	const loadLatest = async () => {
		setLoadingLatest(true);
		await settle(onLoadLatest()).finally(() => setLoadingLatest(false));
	};

	return (
		<>
			{/* Beside the form, not in it: the dialog's own buttons would nest a form inside this one. */}
			{unsavedChanges.dialog}
			<PageHeader
				back={back}
				headingId={headingId}
				title={entry.name}
				status={
					(entry.state !== "ACTIVE" || entry.origin === "CHANGED_HERE") && (
						<>
							{entry.state !== "ACTIVE" && (
								<StatusBadge def={definitionFor(LEARNING_STATE_DEFS, entry.state)} />
							)}
							{entry.origin === "CHANGED_HERE" && <Badge variant="outline">Changed here</Badge>}
						</>
					)
				}
				description={learningPlace(entry)}
				actions={
					<div className="flex flex-wrap items-center gap-2">
						{!isCompetency && competencies.length > 0 && (
							<Button variant="outline" disabled={busy} onClick={() => setChoosing(true)}>
								Choose competencies
							</Button>
						)}
						<EntryMenu entry={entry} disabled={busy} onSetState={onSetState} onDelete={onDelete} />
					</div>
				}
			/>
			{entry.releaseOffered && (
				<Alert>
					<Library aria-hidden />
					<AlertTitle>
						The catalog has a new text for this {learningKindName(entry.kind).toLowerCase()}
					</AlertTitle>
					<AlertDescription>Your text stays as it is until you decide.</AlertDescription>
					<AlertAction>
						<Button variant="outline" size="sm" render={releaseLink}>
							Compare
						</Button>
					</AlertAction>
				</Alert>
			)}
			<form
				noValidate
				// A field that takes the focus, or that a problem leads to, comes out from under the bar.
				className="flex flex-col gap-6 [&_:focus]:scroll-mt-44 [&_[data-slot=field]]:scroll-mt-44"
				onSubmit={(event) => {
					event.preventDefault();
					if (conflict === null) {
						send("save", async () => onSaveDraft(written));
					}
				}}
			>
				<StickyBar className="pb-1">
					<AlertRegion priority="assertive">
						{conflict !== null && (
							<Alert variant="warning">
								<AlertTitle>{conflictTitle(conflict)}</AlertTitle>
								<AlertDescription>
									<p>
										{conflict.reason === "CHANGED" &&
											"Your text is still here, and it is not saved. Save it over theirs, or load theirs and lose what you wrote."}
										{conflict.reason === "GONE" &&
											"Another admin published or discarded it. Your text is still here, and it is not saved."}
										{conflict.reason === "OTHER_VERSION" &&
											"Another admin published a text or put another version in use. Your text is still here, and it is not saved."}
									</p>
									<div className="mt-3 flex flex-wrap gap-2">
										<Button
											ref={keepFocusAfterSaveOver}
											type="button"
											size="sm"
											pending={pending === "SAVE"}
											disabled={busy}
											onClick={() => send("save", async () => onSaveOver(shown))}
										>
											{conflict.reason === "CHANGED" ? "Save mine" : "Save as a new draft"}
										</Button>
										<Button
											ref={keepFocusAfterLoad}
											type="button"
											variant="outline"
											size="sm"
											pending={loadingLatest}
											disabled={busy}
											onClick={() => {
												void loadLatest();
											}}
										>
											{conflict.reason === "CHANGED" ? "Load theirs" : "Load the published text"}
										</Button>
									</div>
								</AlertDescription>
							</Alert>
						)}
						{refusal !== null && (
							<Alert variant="destructive" className={conflict === null ? "mb-3" : "mt-3"}>
								<AlertTitle>
									{refusal.write === "PUBLISH"
										? "This text is not published"
										: "This draft is not saved"}
								</AlertTitle>
								<AlertDescription>{refusal.reason}</AlertDescription>
							</Alert>
						)}
					</AlertRegion>
					{conflict === null && (
						<div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
							<div className="min-w-0 space-y-1 text-sm text-pretty text-muted-foreground">
								<p>
									<DraftNote entry={entry} isDirty={isDirty} />
								</p>
								{toPublish.length > 0 && (
									<p>
										To publish, it still needs{" "}
										{andList.format([...new Set(toPublish.map(({ missing }) => missing))])}.
									</p>
								)}
							</div>
							<div className="flex shrink-0 flex-wrap gap-2">
								{entry.state !== "DRAFT" && readRevision !== null && (
									<Button
										ref={keepFocusAfterDiscard}
										type="button"
										variant="quiet"
										pending={pending === "DISCARD"}
										disabled={busy}
										onClick={() => setDiscarding(readRevision)}
									>
										Discard draft
									</Button>
								)}
								<Button
									type="submit"
									variant="outline"
									pending={pending === "SAVE"}
									disabled={busy || !isDirty}
								>
									Save draft
								</Button>
								<Button
									type="button"
									pending={pending === "PUBLISH"}
									disabled={busy || !(isDirty || readRevision !== null)}
									data-agent-confirm="Publish this text. Members see it at once."
									onClick={() =>
										send("publish", async () => {
											const answer = await onPublish({ ...written, changes: isDirty });
											return answer !== "REFUSED";
										})
									}
								>
									Publish
								</Button>
							</div>
						</div>
					)}
				</StickyBar>
				{refreshFailure !== undefined && (
					<QueryErrorAlert title="We could not refresh this text" {...refreshFailure} />
				)}
				<FormErrorSummary key={refused.count} errors={shownProblems} />
				<fieldset disabled={pending !== null || loadingLatest} className="contents">
					<EntryTextEditor
						id={id}
						value={shown}
						onChange={change}
						view={view}
						onViewChange={setView}
						errors={{
							name: problemOf(fieldIds.name),
							summary: problemOf(fieldIds.summary),
							page: problemOf(fieldIds.page),
						}}
					/>
				</fieldset>
			</form>
			<ConfirmDialog
				subject={discarding === null ? null : { name: entry.name, revision: discarding }}
				title={({ name }) => `Discard the draft of ${name}?`}
				description="The draft is deleted, with the changes that you did not save. The published text stays as it is."
				confirmLabel="Discard draft"
				onConfirm={(draft) => {
					void settle(onDiscardDraft(draft.revision));
				}}
				onClose={() => setDiscarding(null)}
			/>
			<MaterialCompetenciesDialog
				material={entry}
				competencies={competencies}
				open={choosing}
				pending={pending === "COMPETENCIES"}
				onOpenChange={setChoosing}
				onSubmit={onSetCompetencies}
			/>
		</>
	);
}

const NOT_REFUSED: { count: number; write: "save" | "publish" } = { count: 0, write: "save" };

/** A problem and, for the line beside Publish, what the text still needs. */
type TextProblem = FormError & { missing: string };

/** The server's limit for the description of a picture. */
const MAX_PICTURE_DESCRIPTION_LENGTH = 300;

/** Why the text cannot be published, in the order of the fields. */
function publishProblems(
	content: DraftContent,
	isCompetency: boolean,
	fieldIds: ReturnType<typeof entryTextFieldIds>,
	revealPage: () => void,
): TextProblem[] {
	const page = content.page ?? "";
	const inPage = { fieldId: fieldIds.page, reveal: revealPage };
	const problems: (TextProblem | false)[] = [
		!hasText(content.name) && {
			fieldId: fieldIds.name,
			message: "Enter a name.",
			missing: "a name",
		},
		!hasText(content.summary) && {
			fieldId: fieldIds.summary,
			message: "Enter a summary.",
			missing: "a summary",
		},
		!isCompetency &&
			!hasText(page) && {
				...inPage,
				message: "Write the page. Only a competency can have none.",
				missing: "a page",
			},
		// The descriptions as Markdown reads them: text in a code example is no picture line.
		...content.pictures.map(({ fileName }): TextProblem | false => {
			const descriptions = figureDescriptions(page, fileName);
			if (descriptions.length === 0) {
				return {
					...inPage,
					message: `Show ${fileName} in the page with a description, or remove it.`,
					missing: `a place in the page for ${fileName}`,
				};
			}
			if (descriptions.includes("")) {
				return {
					...inPage,
					message: `Say what ${fileName} shows in each place where the page shows it.`,
					missing: `a description of ${fileName}`,
				};
			}
			if (descriptions.includes(PICTURE_PLACEHOLDER)) {
				return {
					...inPage,
					message: `Replace “${PICTURE_PLACEHOLDER}” with what ${fileName} shows.`,
					missing: `a description of ${fileName}`,
				};
			}
			return (
				descriptions.some(({ length }) => length > MAX_PICTURE_DESCRIPTION_LENGTH) && {
					...inPage,
					message: `Shorten the description of ${fileName} to ${MAX_PICTURE_DESCRIPTION_LENGTH} characters.`,
					missing: `a shorter description of ${fileName}`,
				}
			);
		}),
	];
	return problems.filter((problem) => problem !== false);
}

function conflictTitle(conflict: EntryConflict) {
	if (conflict.reason === "OTHER_VERSION") {
		return "Another text is in use now";
	}
	if (conflict.reason === "GONE") {
		return "This draft is no longer there";
	}
	const { updatedBy, updatedAt } = conflict;
	return (
		<>
			{updatedBy === null ? "Another admin" : accountName(updatedBy)} saved this draft
			{updatedAt !== null && (
				<>
					{" "}
					<RelativeTime value={updatedAt} />
				</>
			)}
		</>
	);
}

function DraftNote({ entry, isDirty }: { entry: ManagedEntry; isDirty: boolean }) {
	if (isDirty) {
		return "You have changes that are not saved.";
	}
	if (entry.draft === null) {
		// An archived entry is not on Learning, and it still opens from what names it.
		return entry.state === "ARCHIVED"
			? "This is the published text. An earlier Check or Finding still opens it."
			: "Members see this text.";
	}
	return (
		<>
			Draft saved <RelativeTime value={entry.draft.updatedAt} />
			{entry.draft.updatedBy !== null && ` by ${accountName(entry.draft.updatedBy)}`}.{" "}
			{entry.state === "DRAFT" && "Members do not see it."}
			{entry.state === "ACTIVE" && "Members see the published text until you publish this one."}
			{entry.state === "ARCHIVED" && "An earlier Check or Finding still opens the published text."}
		</>
	);
}

function EntryMenu({
	entry,
	disabled,
	onSetState,
	onDelete,
}: {
	entry: ManagedEntry;
	disabled: boolean;
	onSetState: LearningEntryManagePageProps["onSetState"];
	onDelete: LearningEntryManagePageProps["onDelete"];
}) {
	// The server refuses to delete what a criterion, a Check or a Finding names.
	const deletes = entry.namedBy.length === 0;
	if (!deletes && entry.state === "DRAFT") {
		return null;
	}
	return (
		<DropdownMenu>
			<DropdownMenuTrigger
				render={
					<Button variant="outline" size="icon" aria-label={`More actions for ${entry.name}`}>
						<MoreHorizontal />
					</Button>
				}
			/>
			<DropdownMenuContent align="end">
				{entry.state === "ACTIVE" && (
					<DropdownMenuItem disabled={disabled} onSelect={() => onSetState(entry, "ARCHIVED")}>
						Archive
					</DropdownMenuItem>
				)}
				{entry.state === "ARCHIVED" && (
					<DropdownMenuItem disabled={disabled} onSelect={() => onSetState(entry, "ACTIVE")}>
						Restore
					</DropdownMenuItem>
				)}
				{deletes && (
					<DropdownMenuItem
						variant="destructive"
						disabled={disabled}
						onSelect={() => onDelete(entry)}
					>
						Delete
					</DropdownMenuItem>
				)}
			</DropdownMenuContent>
		</DropdownMenu>
	);
}
