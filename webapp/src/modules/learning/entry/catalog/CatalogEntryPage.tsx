import { deepEqual } from "@tanstack/react-router";
import { keepFocus } from "@ui-sdk/core";
import { type ReactElement, type ReactNode, useEffect, useId, useRef, useState } from "react";
import { flushSync } from "react-dom";
import type { CatalogContent, LearningCatalogItem } from "@/api/types.gen";

import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { focusFormError, type FormError } from "@/components/patterns/forms/form-error";
import { FormErrorSummary } from "@/components/patterns/forms/FormErrorSummary";
import { useUnsavedChanges } from "@/components/patterns/forms/use-unsaved-changes";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { StickyBar } from "@/components/patterns/page/StickyBar";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";
import { andList, hasText } from "@/lib/text";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import {
	entryFieldId,
	type EntryKindText,
	errorsOf,
	type TextProblem,
	textProblems,
} from "@/modules/learning/entry/entry-text";
import { typeName, typeNoun } from "@/modules/learning/entry/entry-words";
import { EntryLinks } from "@/modules/learning/entry/EntryLinks";
import { EntryChoice } from "@/modules/learning/entry/EntryLinksDialog";
import { type EntryPageView, EntryTextEditor } from "@/modules/learning/entry/EntryTextEditor";
import { canHelpWith, helpsWithNothing, needsNoHelp } from "@/modules/learning/entry/what-helps";

import { catalogRef, type ShownCatalogEntry } from "./catalog-entry";
import { CatalogEntryBadges } from "./CatalogEntryBadges";
import { CatalogEntryMenu } from "./CatalogEntryMenu";
import { ReleasedText } from "./ReleasedText";

/** The write of this entry that is on its way. */
export type CatalogWrite = "SAVE" | "KEEP" | "RESET" | "OFFER";

/** The mark of a competency, for the control that the route brings. */
export interface CompetencyLookProps {
	name: string;
	icon: string | null;
	color: string | null;
	onChange: (look: { icon?: string; color?: string }) => void;
}

export interface CatalogEntryPageProps {
	/** The way back to the catalog. */
	back: ReactNode;
	/**
	 * `error` shows no text, so it also ends what the admin wrote. A later read that fails stays
	 * `ready` with `refreshFailure` (`lastReadState`).
	 */
	state: PanelState<{
		entry: ShownCatalogEntry;
		/** Every entry of the catalog, for the links. */
		items: readonly LearningCatalogItem[];
		/** `false` while `items` can be older than `entry`: nothing counts as gone from the catalog. */
		itemsCurrent: boolean;
		refreshFailure?: RefreshFailure;
	}>;
	/** What this kind of entry adds to the name and the summary. */
	kindText: EntryKindText;
	/** Chooses the icon and the color of a competency. */
	look: (props: CompetencyLookProps) => ReactNode;
	/** A link without content to the page of another entry. */
	entryLink: (entry: Pick<LearningCatalogItem, "key">) => ReactElement;
	pending: CatalogWrite | null;
	/**
	 * Another admin saved the entry first, or the catalog no longer has it. `state` then still holds
	 * the last text, so that nothing the admin wrote is lost.
	 */
	conflict: "CHANGED" | "GONE" | null;
	/** Why the server refused what the text holds, in its own sentence. The text stays on the screen. */
	refusal: string | null;
	/**
	 * Answers whether the catalog has the text. On `true` the page drops the admin's text and shows
	 * what `state` holds, so answer only after `state` has the server's text. `tag` is the one that
	 * the admin read before the first change, or `null` to add the entry.
	 */
	onSave: (content: CatalogContent, tag: string | null) => Promise<boolean>;
	/** After a conflict: saves this content over what the server has now. */
	onSaveOver: (content: CatalogContent) => Promise<boolean>;
	/** After a conflict: reads what the server has now. On `true` the page drops the admin's text. */
	onLoadLatest: () => Promise<boolean>;
	/** Runs at once: the text that was written here stays, and the new one no longer waits. */
	onKeep: (tag: string) => void;
	/** Runs after the admin said yes: back to the text from Hephaestus, or out of the catalog without one. */
	onReset: (entry: { name: string; tag: string; released: boolean }) => void;
	/** Runs at once. The host offers Undo. */
	onSetOffered: (entry: { name: string; tag: string }, offered: boolean) => void;
}

/** One entry of the catalog of the instance: its text, what helps with it, and the text from Hephaestus. */
export function CatalogEntryPage({ back, state, ...page }: CatalogEntryPageProps) {
	if (state.status !== "ready") {
		return (
			<PageLayout width="focused">
				<PageHeader back={back} title={PAGE_LABELS["instance-learning-catalog"]} />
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
	return (
		<PageLayout width="focused">
			<Entry key={state.entry.key} back={back} {...state} {...page} />
		</PageLayout>
	);
}

/** What the admin changed, and the entry that the change started from. */
interface Edit {
	from: ShownCatalogEntry;
	content: CatalogContent;
}

/**
 * The tag that a save names. Undo of an exclusion, or a change of it elsewhere, gives the entry a new
 * tag and leaves each text as it was. Then the newer tag still stands for what the admin read.
 */
function readTag({ from }: Edit, now: ShownCatalogEntry) {
	const sameTexts =
		from.state === now.state &&
		deepEqual(from.content, now.content) &&
		deepEqual(from.released, now.released);
	return sameTexts ? now.tag : from.tag;
}

function Entry({
	back,
	entry,
	items,
	itemsCurrent,
	refreshFailure,
	kindText,
	look,
	entryLink,
	pending,
	conflict: reported,
	refusal,
	onSave,
	onSaveOver,
	onLoadLatest,
	onKeep,
	onReset,
	onSetOffered,
}: Omit<CatalogEntryPageProps, "state"> & {
	entry: ShownCatalogEntry;
	items: readonly LearningCatalogItem[];
	itemsCurrent: boolean;
	refreshFailure?: RefreshFailure;
}) {
	const id = useId();
	const headingId = `${id}-heading`;
	const [edit, setEdit] = useState<Edit | null>(null);
	const [view, setView] = useState<EntryPageView>("write");
	// The count remounts the summary, so a second refused press announces the same problems again.
	const [refusedSaves, setRefusedSaves] = useState(0);
	const [loadingLatest, setLoadingLatest] = useState(false);
	// What the admin asked to end. A refresh behind the question must not change it.
	const [ending, setEnding] = useState<{
		name: string;
		tag: string;
		released: boolean;
		waits: boolean;
	} | null>(null);

	const { type, tag } = entry;
	const noun = typeNoun(type);
	const isNew = tag === null;
	const isDirty = edit !== null;
	const content = edit?.content ?? entry.content;
	const { text } = content;
	const busy = pending !== null || loadingLatest;
	// Without a text of this admin, the one on the screen is theirs, and nothing is left to choose.
	const conflict = reported === "CHANGED" && !isDirty ? null : reported;
	const isGone = conflict === "GONE";
	// A field that sent the form with Enter loses the focus while the fields are disabled.
	const sentFrom = useRef<Element | null>(null);
	useEffect(() => {
		const field = sentFrom.current;
		if (!busy && field instanceof HTMLElement) {
			sentFrom.current = null;
			keepFocus(() => field);
		}
	}, [busy]);
	const savedName = entry.content.text.name;

	const byKey = new Map(items.map((item) => [item.key, item]));
	const nameOf = (key: string) => byKey.get(key)?.name ?? key;
	const refsOf = (keys: readonly string[]) =>
		keys.flatMap((key) => {
			const item = byKey.get(key);
			return item === undefined ? [] : [catalogRef(item)];
		});
	// A release can drop an entry that a text still names. The server refuses a save that names it.
	// With an older list the same name can be an entry that another admin just added.
	const unlisted = content.helpedBy.filter((key) => !byKey.has(key));
	const gone = itemsCurrent ? unlisted : [];
	const waitsForList = !itemsCurrent && unlisted.length > 0;
	const helpedBy = content.helpedBy.filter((key) => byKey.has(key));
	const links = {
		helpedBy: refsOf(helpedBy),
		helpsWith: items.filter((item) => item.helpedBy.includes(entry.key)).map(catalogRef),
	};

	const unsavedChanges = useUnsavedChanges({
		isDirty,
		description: "The changes that you did not save will be lost if you leave.",
	});
	const change = (part: Partial<CatalogContent>) => {
		const from = edit?.from ?? entry;
		const next = { ...content, ...part };
		setEdit(deepEqual(next, from.content) ? null : { from, content: next });
	};
	const settle = async (answer: Promise<boolean>) => {
		const sent = edit;
		if (await answer) {
			setEdit((current) => (current === sent ? null : current));
			setRefusedSaves(0);
		}
	};

	const problems = textProblems(text, kindText);
	const shownProblems = refusedSaves > 0 ? problems : [];
	const formErrorOf = ({ field, message }: TextProblem): FormError => ({
		fieldId: entryFieldId(id, field),
		message,
		...(field === "page" && { reveal: () => setView("write") }),
	});
	const send = (write: (content: CatalogContent) => Promise<boolean>) => {
		// Enter in a field sends the form also while its button is disabled.
		if (busy || waitsForList || !(isDirty || isNew || isGone)) {
			return;
		}
		const [first] = problems;
		if (first) {
			// The summary mounts above the field, so it is in the page before the field scrolls into view.
			flushSync(() => setRefusedSaves((count) => count + 1));
			focusFormError(formErrorOf(first));
			return;
		}
		void settle(write({ ...content, helpedBy }));
	};
	const loadLatest = async () => {
		setLoadingLatest(true);
		await settle(onLoadLatest()).finally(() => setLoadingLatest(false));
	};
	const askToEnd = (read: string) =>
		setEnding({
			name: savedName,
			tag: read,
			released: entry.released !== null,
			waits: entry.state === "RELEASE_WAITING",
		});
	const changedHere = entry.state !== "RELEASED";

	return (
		<>
			{/* Beside the form, not in it: the dialog's own buttons would nest a form inside this one. */}
			{unsavedChanges.dialog}
			<PageHeader
				back={back}
				headingId={headingId}
				title={savedName}
				status={!isNew && (changedHere || !entry.offered) && <CatalogEntryBadges entry={entry} />}
				description={isNew ? `New ${noun} of the catalog.` : `${typeName(type)} of the catalog.`}
				actions={
					tag === null || isGone ? undefined : (
						<CatalogEntryMenu
							name={savedName}
							offered={entry.offered}
							pending={busy}
							unsaved={isDirty}
							onSetOffered={(offered) => onSetOffered({ name: savedName, tag }, offered)}
							end={
								changedHere
									? {
											label:
												entry.released === null ? `Delete ${noun}` : "Use the text from Hephaestus",
											onSelect: () => askToEnd(tag),
										}
									: undefined
							}
						/>
					)
				}
			/>
			{tag !== null && !isGone && (
				<ReleasedText
					entry={entry}
					nameOf={nameOf}
					unsaved={isDirty}
					pending={pending === "KEEP" || pending === "RESET" ? pending : null}
					busy={busy}
					decidedFocusId={headingId}
					onTake={() => askToEnd(tag)}
					onKeep={() => onKeep(tag)}
				/>
			)}
			<form
				noValidate
				// A field that takes the focus, or that a problem leads to, comes out from under the bar.
				className="flex flex-col gap-6 [&_:focus]:scroll-mt-44 [&_[data-slot=field]]:scroll-mt-44"
				onSubmit={(event) => {
					event.preventDefault();
					if (conflict === null) {
						send(async (next) => {
							sentFrom.current = document.activeElement;
							return onSave(next, edit ? readTag(edit, entry) : tag);
						});
					}
				}}
			>
				<StickyBar className="pb-1">
					<AlertRegion priority="assertive">
						{conflict !== null && (
							<ConflictAlert
								conflict={conflict}
								noun={noun}
								headingId={headingId}
								pending={pending === "SAVE"}
								loading={loadingLatest}
								busy={busy}
								canSave={!waitsForList}
								onSaveOver={() => send(onSaveOver)}
								onLoad={() => {
									void loadLatest();
								}}
							/>
						)}
						{refusal !== null && (
							<Alert variant="destructive" className={conflict === null ? "mb-3" : "mt-3"}>
								<AlertTitle>This text is not saved</AlertTitle>
								<AlertDescription>{refusal}</AlertDescription>
							</Alert>
						)}
					</AlertRegion>
					{conflict === null && (
						<div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
							<div className="min-w-0 space-y-1 text-sm text-pretty text-muted-foreground">
								<p>{saveNote({ isNew, isDirty, offered: entry.offered })}</p>
								{problems.length > 0 && (
									<p>
										To save it, you still need{" "}
										{andList.format([...new Set(problems.map(({ missing }) => missing))])}.
									</p>
								)}
							</div>
							<Button
								type="submit"
								className="shrink-0 self-start sm:self-auto"
								focusableWhenDisabled
								pending={pending === "SAVE"}
								disabled={busy || waitsForList || !(isDirty || isNew)}
								data-agent-confirm={
									entry.offered
										? "Save this text. Workspaces can take it at once."
										: "Save this text in the catalog."
								}
							>
								{isNew ? "Add to the catalog" : "Save"}
							</Button>
						</div>
					)}
				</StickyBar>
				{refreshFailure !== undefined && (
					<QueryErrorAlert title="We could not refresh this text" {...refreshFailure} />
				)}
				<FormErrorSummary key={refusedSaves} errors={shownProblems.map(formErrorOf)} />
				<fieldset disabled={busy} className="contents">
					{type === "COMPETENCY" && (
						<div className="flex items-center gap-2 text-sm">
							{look({
								name: hasText(text.name) ? text.name : savedName,
								icon: content.icon,
								color: content.color,
								onChange: change,
							})}
							<span aria-hidden>Icon and color</span>
						</div>
					)}
					<EntryTextEditor
						id={id}
						value={text}
						onChange={(next) => change({ text: next })}
						view={view}
						onViewChange={setView}
						errors={errorsOf(shownProblems)}
						fields={kindText.fields}
						withoutPage={kindText.page(text) === "NONE"}
					/>
					{!needsNoHelp(type) && (
						<div className="space-y-3">
							<EntryLinks
								entry={links}
								side="helpedBy"
								busy={busy}
								entryLink={entryLink}
								note="Save keeps a change here with the text."
								onOrder={async ({ to }) => {
									change({ helpedBy: to });
									return true;
								}}
							/>
							{gone.length > 0 && (
								<p className="text-sm text-muted-foreground">
									{andList.format(gone)} {gone.length === 1 ? "is" : "are"} no longer in the
									catalog. The next save leaves {gone.length === 1 ? "it" : "them"} out.
								</p>
							)}
							<Collapsible>
								<CollapsibleSummary>Choose what helps</CollapsibleSummary>
								<CollapsibleContent className="pt-3">
									<EntryChoice
										choices={items
											.filter((item) => item.key !== entry.key && canHelpWith(item.type, type))
											.map(catalogRef)}
										chosen={helpedBy}
										disabled={busy}
										onChange={(chosen) => change({ helpedBy: chosen })}
									/>
								</CollapsibleContent>
							</Collapsible>
						</div>
					)}
				</fieldset>
			</form>
			{!isNew && !helpsWithNothing(type) && (
				<EntryLinks
					entry={links}
					side="helpsWith"
					busy={busy}
					entryLink={entryLink}
					note="You choose it there."
				/>
			)}
			<ConfirmDialog
				subject={ending}
				title={({ name, released, waits }) => {
					if (!released) {
						return `Delete “${name}”?`;
					}
					return waits
						? `Take the new text of “${name}”?`
						: `Use the text from Hephaestus for “${name}”?`;
				}}
				description={({ released }) =>
					released
						? "The text that was written here is deleted, and you cannot undo this. A workspace that has it keeps its own text."
						: "It leaves the catalog, and you cannot undo this. A workspace that has it keeps it."
				}
				confirmLabel={({ released, waits }) => {
					if (!released) {
						return `Delete ${noun}`;
					}
					return waits ? "Take the new text" : "Use the text from Hephaestus";
				}}
				onConfirm={onReset}
				onClose={() => setEnding(null)}
			/>
		</>
	);
}

/** The server has another text than this page, or none. The admin chooses which one stays. */
function ConflictAlert({
	conflict,
	noun,
	headingId,
	pending,
	loading,
	busy,
	canSave,
	onSaveOver,
	onLoad,
}: {
	conflict: "CHANGED" | "GONE";
	noun: string;
	/** Takes the focus when the choice ends this alert. */
	headingId: string;
	pending: boolean;
	loading: boolean;
	busy: boolean;
	canSave: boolean;
	onSaveOver: () => void;
	onLoad: () => void;
}) {
	const keepFocusAfterSave = useFocusOnLeave(headingId);
	const keepFocusAfterLoad = useFocusOnLeave(headingId);
	const changed = conflict === "CHANGED";
	return (
		<Alert variant="warning">
			<AlertTitle>
				{changed
					? `Another admin changed this ${noun}`
					: `This ${noun} is no longer in the catalog`}
			</AlertTitle>
			<AlertDescription>
				<p>
					{changed
						? "Your text is still here, and it is not saved. Save it over theirs, or load theirs and lose what you wrote."
						: "The text on this page is still here, and it is not saved. Workspaces can take it after you add it again."}
				</p>
				<div className="mt-3 flex flex-wrap gap-2">
					<Button
						ref={keepFocusAfterSave}
						type="button"
						size="sm"
						pending={pending}
						disabled={busy || !canSave}
						onClick={onSaveOver}
					>
						{changed ? "Save mine" : "Add it again"}
					</Button>
					{changed && (
						<Button
							ref={keepFocusAfterLoad}
							type="button"
							variant="outline"
							size="sm"
							pending={loading}
							disabled={busy}
							onClick={onLoad}
						>
							Load theirs
						</Button>
					)}
				</div>
			</AlertDescription>
		</Alert>
	);
}

function saveNote({
	isNew,
	isDirty,
	offered,
}: {
	isNew: boolean;
	isDirty: boolean;
	offered: boolean;
}) {
	if (isNew) {
		return "The catalog does not have it yet. Workspaces can take it after you add it.";
	}
	if (isDirty) {
		return offered
			? "You have changes that are not saved. Workspaces can take them after you save."
			: "You have changes that are not saved.";
	}
	return offered
		? "Workspaces can take this text, and a new workspace starts with it."
		: "No workspace can take it. A workspace that has it keeps it.";
}
