import { deepEqual } from "@tanstack/react-router";
import { keepFocus } from "@ui-sdk/core";
import { Library } from "lucide-react";
import { type ReactElement, type ReactNode, useEffect, useId, useRef, useState } from "react";
import { flushSync } from "react-dom";
import type { LearningRef, LearningVersion, ManagedLearningEntry } from "@/api/types.gen";

import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { focusFormError, type FormError } from "@/components/patterns/forms/form-error";
import { FormErrorSummary } from "@/components/patterns/forms/FormErrorSummary";
import { useUnsavedChanges } from "@/components/patterns/forms/use-unsaved-changes";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { StickyBar } from "@/components/patterns/page/StickyBar";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import {
	Alert,
	AlertAction,
	AlertDescription,
	AlertRegion,
	AlertTitle,
} from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { accountName } from "@/domain/people/account-name";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";
import { andList } from "@/lib/text";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import { DeleteDraftQuestion } from "./DeleteDraftQuestion";
import type { EntryConflict } from "./entry-conflict";
import {
	entryFieldId,
	type EntryKindText,
	type EditableText,
	errorsOf,
	type TextProblem,
	textProblems,
} from "./entry-text";
import { typeNoun } from "./entry-words";
import { EntryLinks } from "./EntryLinks";
import { EntryLinksDialog, type LinkSide, type ListChange } from "./EntryLinksDialog";
import { EntryMenu } from "./EntryMenu";
import { type EntryPageView, EntryTextEditor } from "./EntryTextEditor";
import { EntryVersionList, type EntryVersionListProps } from "./EntryVersionList";
import { entryPlace } from "./manage-words";
import { EntryBadges } from "./ManageRows";
import { helpsWithNothing, needsNoHelp } from "./what-helps";

/** The write of this entry that is on its way. */
export type EntryWrite = "SAVE" | "PUBLISH" | "DISCARD" | "LINKS" | "STATE" | "DELETE";

/** A text for the server, with what the admin read before the first change. */
export interface EntryTextWrite {
	content: EditableText;
	/** The draft that was open then. `null`: the entry had none, and this write starts one. */
	expectedRevision: number | null;
	/**
	 * For a write that starts a draft: the version whose text the admin changed. `null` with a draft
	 * open, and for an entry that was never published.
	 */
	currentVersion: number | null;
}

export type PublishAnswer = "PUBLISHED" | "SAVED" | "REFUSED";

/** What the admin changed and what the change started from. The page holds none while it shows the server's text. */
interface TextEdit {
	revision: number | null;
	version: number | null;
	base: EditableText;
	text: EditableText;
}

export interface EntryManagePageProps {
	/** The way back to the list. */
	back: ReactNode;
	/**
	 * `error` shows no text, so it also ends what the admin wrote. Give it only when there is nothing
	 * to show: the first read failed, or the server refused it. A later read that fails without such an
	 * answer stays `ready` with `refreshFailure` (`lastReadState`).
	 */
	state: PanelState<{
		entry: ManagedLearningEntry;
		/** The draft if the entry has one. Otherwise the text that is published. */
		content: EditableText;
		/** Set when the latest read failed, so `entry` and `content` are the last known ones. */
		refreshFailure?: RefreshFailure;
	}>;
	versions: EntryVersionListProps["state"];
	readingVersion: EntryVersionListProps["reading"];
	/** Every entry of the workspace, for the choice of a link. */
	entries: readonly ManagedLearningEntry[];
	/** What this kind of entry adds to the name and the summary. */
	kindText: EntryKindText;
	/**
	 * Whether Hephaestus checks work against the entry, from Reviews. Only a practice that is in use
	 * shows it.
	 */
	practiceReviews?: ReactNode;
	/** A link without content to the Manage page of another entry. */
	entryLink: (entry: LearningRef) => ReactElement;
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
	onSaveOver: (content: EditableText) => Promise<boolean>;
	/** After a conflict: reads what the server has now. On `true` the page drops the admin's text. */
	onLoadLatest: () => Promise<boolean>;
	/** Answers whether the change is saved. Also called for a new order of what helps. */
	onSetLinks: (entry: ManagedLearningEntry, side: LinkSide, change: ListChange) => Promise<boolean>;
	/** Runs at once. The host offers Undo. */
	onSetState: (entry: ManagedLearningEntry, state: "ACTIVE" | "ARCHIVED") => void;
	/** Runs after the admin said yes. Only for an entry that nobody published. */
	onDelete: (entry: ManagedLearningEntry) => void;
	/**
	 * Runs at once: the version that was in use stays in the list. The entry is the one that the page
	 * showed, so the server can refuse when another version is in use by then.
	 */
	onUseVersion: (version: LearningVersion, entry: ManagedLearningEntry) => void;
	onReadVersion: EntryVersionListProps["onRead"];
	onCloseVersion: EntryVersionListProps["onCloseReading"];
}

/**
 * Learning > Manage, one entry of any kind: its text, what it helps with, what helps with it, and its
 * versions.
 *
 * An admin writes in a draft that members do not see, and publishes it as the next version. When a
 * second admin saved the same draft first, the page keeps the text and asks which one stays.
 */
export function EntryManagePage({
	back,
	state,
	versions,
	readingVersion,
	pendingVersion,
	onUseVersion,
	onReadVersion,
	onCloseVersion,
	practiceReviews,
	...page
}: EntryManagePageProps) {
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
			<Links key={`${entry.key} links`} entry={entry} {...page} />
			{entry.type === "PRACTICE" && entry.state === "ACTIVE" && practiceReviews}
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
	kindText,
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
	onSetState,
	onDelete,
}: Omit<
	EntryManagePageProps,
	| "state"
	| "versions"
	| "readingVersion"
	| "pendingVersion"
	| "onUseVersion"
	| "onReadVersion"
	| "onCloseVersion"
	| "practiceReviews"
	| "entries"
	| "entryLink"
	| "onSetLinks"
> & {
	entry: ManagedLearningEntry;
	content: EditableText;
	refreshFailure: RefreshFailure | undefined;
	versionPending: boolean;
}) {
	const id = useId();
	const headingId = `${id}-heading`;
	const [edit, setEdit] = useState<TextEdit | null>(null);
	const [view, setView] = useState<EntryPageView>("write");
	// The count remounts the summary, so a second refused press announces the same problems again.
	const [refused, setRefused] = useState(NOT_REFUSED);
	// The draft that the admin asked to discard. A refresh behind the question must not change it.
	const [discarding, setDiscarding] = useState<number | null>(null);
	const [loadingLatest, setLoadingLatest] = useState(false);
	const [deleting, setDeleting] = useState<ManagedLearningEntry | null>(null);
	const menuButton = useRef<HTMLButtonElement>(null);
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
	const fieldsDisabled = pending !== null || loadingLatest;
	// A field that sent the form with Enter loses the focus while the fields are disabled.
	const sentFrom = useRef<Element | null>(null);
	useEffect(() => {
		const field = sentFrom.current;
		if (!fieldsDisabled && field instanceof HTMLElement) {
			sentFrom.current = null;
			keepFocus(() => field);
		}
	}, [fieldsDisabled]);
	const unsavedChanges = useUnsavedChanges({
		isDirty,
		// The default says "Your draft": here a draft is what the server already holds.
		description: "The changes that you did not save will be lost if you leave.",
	});

	const change = (text: EditableText) => {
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

	// A draft holds unfinished work, so it only needs what the server cannot store without. A publication needs the whole text.
	const toPublish = textProblems(shown, kindText);
	const problemsOf = {
		save: toPublish.filter(({ inDraft }) => inDraft === true),
		publish: toPublish,
	};
	const shownProblems = refused.count > 0 ? problemsOf[refused.write] : [];
	const formErrorOf = ({ field, message }: TextProblem): FormError => ({
		fieldId: entryFieldId(id, field),
		message,
		...(field === "page" && { reveal: () => setView("write") }),
	});

	const send = (kind: "save" | "publish", write: () => Promise<boolean>) => {
		const [first] = problemsOf[kind];
		if (first) {
			// The summary mounts above the field, so it is in the page before the field scrolls into view.
			flushSync(() => setRefused(({ count }) => ({ count: count + 1, write: kind })));
			focusFormError(formErrorOf(first));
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
						<EntryBadges entry={entry} />
					)
				}
				description={entryPlace(entry)}
				actions={
					<EntryMenu
						entry={entry}
						pending={busy}
						// A delete leads to the list, so the heading of this page goes too.
						removedFocusId="main-content"
						triggerRef={menuButton}
						onSetState={onSetState}
						onDelete={setDeleting}
					/>
				}
			/>
			{entry.releaseOffered && (
				<Alert>
					<Library aria-hidden />
					<AlertTitle>The catalog has a new text for this {typeNoun(entry.type)}</AlertTitle>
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
					if (conflict === null && isDirty && !busy) {
						sentFrom.current = document.activeElement;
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
									<p>{(isDirty ? CONFLICT_WITH_TEXT : CONFLICT_WITHOUT_TEXT)[conflict.reason]}</p>
									<div className="mt-3 flex flex-wrap gap-2">
										{isDirty && (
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
										)}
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
									focusableWhenDisabled
									pending={pending === "SAVE"}
									disabled={busy || !isDirty}
								>
									Save draft
								</Button>
								<Button
									type="button"
									focusableWhenDisabled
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
				<FormErrorSummary key={refused.count} errors={shownProblems.map(formErrorOf)} />
				<fieldset disabled={fieldsDisabled} className="contents">
					<EntryTextEditor
						id={id}
						value={shown}
						onChange={change}
						view={view}
						onViewChange={setView}
						errors={errorsOf(shownProblems)}
						fields={kindText.fields}
						placeCanStay={(edit?.base ?? content).placeHidden === true}
						withoutPage={kindText.page(shown) === "NONE"}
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
			<DeleteDraftQuestion
				entry={deleting}
				finalFocus={() => menuButton.current}
				onConfirm={onDelete}
				onClose={() => setDeleting(null)}
			/>
		</>
	);
}

/** Both lists of links. They are no part of the draft: each change is saved at once. */
function Links({
	entry,
	entries,
	pending,
	entryLink,
	onSetLinks,
}: Pick<EntryManagePageProps, "entries" | "pending" | "entryLink" | "onSetLinks"> & {
	entry: ManagedLearningEntry;
}) {
	// The side stays while the dialog closes, so the dialog does not change under the reader.
	const [choosing, setChoosing] = useState<{ side: LinkSide; open: boolean }>({
		side: "helpsWith",
		open: false,
	});
	const sides: LinkSide[] = [
		...(needsNoHelp(entry.type) ? [] : ["helpedBy" as const]),
		...(helpsWithNothing(entry.type) ? [] : ["helpsWith" as const]),
	];
	return (
		<>
			{sides.map((side) => (
				<EntryLinks
					key={side}
					entry={entry}
					side={side}
					busy={pending !== null}
					entryLink={entryLink}
					onChoose={() => setChoosing({ side, open: true })}
					onOrder={async (change) => onSetLinks(entry, side, change)}
				/>
			))}
			<EntryLinksDialog
				entry={entry}
				side={choosing.side}
				entries={entries}
				open={choosing.open}
				pending={pending === "LINKS"}
				onOpenChange={(open) => setChoosing((current) => ({ ...current, open }))}
				onSubmit={async (_entry, change) => onSetLinks(entry, choosing.side, change)}
			/>
		</>
	);
}

const CONFLICT_WITH_TEXT: Record<EntryConflict["reason"], string> = {
	CHANGED:
		"Your text is still here, and it is not saved. Save it over theirs, or load theirs and lose what you wrote.",
	GONE: "Another admin published or discarded it. Your text is still here, and it is not saved.",
	OTHER_VERSION:
		"Another version came into use after you started to write. Your text is still here, and it is not saved.",
};

const CONFLICT_WITHOUT_TEXT: Record<EntryConflict["reason"], string> = {
	CHANGED: "It is not published. Load the new text and read it before you publish.",
	GONE: "Another admin published or discarded it.",
	OTHER_VERSION: "Another version came into use after you opened this page.",
};

const NOT_REFUSED: { count: number; write: "save" | "publish" } = { count: 0, write: "save" };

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

function DraftNote({ entry, isDirty }: { entry: ManagedLearningEntry; isDirty: boolean }) {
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
