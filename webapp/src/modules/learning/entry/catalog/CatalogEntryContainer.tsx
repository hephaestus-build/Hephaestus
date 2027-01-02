import { useMutation, useQuery } from "@tanstack/react-query";
import { Link, useNavigate } from "@tanstack/react-router";
import { useState } from "react";

import { getLearningCatalogEntryOptions } from "@/api/@tanstack/react-query.gen";
import {
	getLearningCatalogEntry,
	keepLearningCatalogText,
	resetLearningCatalogEntry,
	saveLearningCatalogEntry,
} from "@/api/sdk.gen";
import type { CatalogContent, LearningType } from "@/api/types.gen";
import { PageBack } from "@/components/patterns/details/PageBack";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { combineReadFailures, keepsLastRead } from "@/lib/panel-state";
import { isProblemType, problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import type { EntryKindText } from "@/modules/learning/entry/entry-text";
import { showLearningRefusal } from "@/modules/learning/entry/use-managed-entries";

import { newCatalogEntry } from "./catalog-entry";
import {
	CatalogEntryPage,
	type CatalogEntryPageProps,
	type CatalogWrite,
} from "./CatalogEntryPage";
import { useCatalogItems } from "./use-catalog-list";
import { CATALOG_WRITE_KEY, useCatalogOffer, useCatalogRefresh } from "./use-catalog-writes";

const CATALOG = "/admin/learning-catalog";
const NOT_REFUSED = { conflict: null, refusal: null };

/** Instance administration > Learning catalog, one entry. */
export function CatalogEntryContainer({
	entryKey,
	added,
	kindText,
	look,
}: {
	entryKey: string;
	/** Set while the admin writes an entry that the catalog does not have yet. */
	added: { type: LearningType; name: string } | undefined;
	/** What an entry of this type adds to the form. No type while the entry loads. */
	kindText: (type: LearningType | undefined) => EntryKindText;
	look: CatalogEntryPageProps["look"];
}) {
	const path = { key: entryKey };
	const navigate = useNavigate();
	const { refresh, refreshList, showEntry, forgetEntry } = useCatalogRefresh();
	const { isOffering, setOffered } = useCatalogOffer();
	const [refused, setRefused] =
		useState<Pick<CatalogEntryPageProps, "conflict" | "refusal">>(NOT_REFUSED);
	// A save over theirs reads first. Both are one write for the page.
	const [savingOver, setSavingOver] = useState(false);

	const options = getLearningCatalogEntryOptions({ path });
	const read = useQuery({ ...options, enabled: added === undefined });
	// The admin may be writing in an entry that somebody deletes, so its text stays on the screen.
	const isGone = read.data !== undefined && problemStatusOf(read.error) === 404;
	useQueryReadRefusal(options.queryKey, read.isError && !isGone, read.error);
	const items = useCatalogItems({ fresh: true });

	const entry = added ? newCatalogEntry(entryKey, added.type, added.name) : read.data;
	const failure = combineReadFailures([added || isGone ? undefined : read, items]);
	const shows =
		(!read.isError || added !== undefined || isGone || keepsLastRead(read)) &&
		(!items.isError || keepsLastRead(items));
	let state: CatalogEntryPageProps["state"] = failure ?? { status: "loading" };
	if (entry !== undefined && items.data !== undefined && shows) {
		state = {
			status: "ready",
			entry,
			items: items.data,
			itemsCurrent: items.isSuccess && !items.isFetching,
			refreshFailure: failure,
		};
	}
	const conflict = isGone ? "GONE" : refused.conflict;

	const save = useMutation({
		mutationKey: CATALOG_WRITE_KEY,
		mutationFn: async ({
			type,
			content,
			tag,
		}: {
			path: { key: string };
			type: LearningType;
			content: CatalogContent;
			tag: string | null;
		}) => {
			const { data } = await saveLearningCatalogEntry({
				path,
				body: { type, tag, content },
				throwOnError: true,
			});
			return data;
		},
		onSuccess: async (saved) => {
			await showEntry(saved);
			await refreshList();
			setRefused(NOT_REFUSED);
			if (added !== undefined) {
				await navigate({
					to: `${CATALOG}/$key`,
					params: path,
					search: ({ chromeWorkspace }) => ({ chromeWorkspace }),
					replace: true,
					// The text is saved, so the page does not ask about unsaved changes.
					ignoreBlocker: true,
				});
			}
			const { name } = saved.content.text;
			toast.success(added ? `“${name}” added to the catalog` : `“${name}” saved`, {
				description: saved.offered
					? "Workspaces can take it now. A workspace that has it keeps its own text."
					: undefined,
			});
		},
		onError: (error) => {
			if (isProblemType(error, "changed-since-shown")) {
				setRefused({ conflict: "CHANGED", refusal: null });
			} else if (problemStatusOf(error) === 404) {
				setRefused({ conflict: "GONE", refusal: null });
			} else if (problemStatusOf(error) === 400 || isProblemType(error, "learning-key-in-use")) {
				setRefused((last) => ({ ...last, refusal: problemDetailOf(error) }));
			} else {
				toast.error("We could not save this text", { description: problemDetailOf(error) });
			}
		},
	});
	const trySave = async (content: CatalogContent, tag: string | null) => {
		if (entry === undefined) {
			return false;
		}
		try {
			await save.mutateAsync({ path, type: entry.type, content, tag });
			return true;
		} catch {
			// `onError` said why.
			return false;
		}
	};

	/** What the server has now: the entry, `null` if it has none, or `undefined` without an answer. */
	const readLatest = async () => {
		try {
			// Not through the query: a refusal there would take the text off the screen.
			const { data } = await getLearningCatalogEntry({ path, throwOnError: true });
			return data;
		} catch (error) {
			return problemStatusOf(error) === 404 ? null : undefined;
		}
	};

	const keep = useMutation({
		mutationKey: CATALOG_WRITE_KEY,
		mutationFn: async ({ tag }: { path: { key: string }; tag: string }) => {
			const { data } = await keepLearningCatalogText({ path, body: { tag }, throwOnError: true });
			return data;
		},
		onSuccess: async (kept) => {
			await showEntry(kept);
			await refreshList();
			toast.success(`“${kept.content.text.name}” keeps your text`);
		},
		onError: async (error) => {
			await refresh(entryKey);
			showLearningRefusal("We could not save your decision", error);
		},
	});

	const reset = useMutation({
		mutationKey: CATALOG_WRITE_KEY,
		mutationFn: async ({
			tag,
		}: {
			path: { key: string };
			tag: string;
			name: string;
			released: boolean;
		}) => resetLearningCatalogEntry({ path, query: { tag }, throwOnError: true }),
		onSuccess: async (_, { name, released }) => {
			if (released) {
				await refresh(entryKey);
				toast.success(`“${name}” has the text from Hephaestus`);
				return;
			}
			// Away from the page of the entry first: with the next read it has none.
			await navigate({
				to: CATALOG,
				search: ({ chromeWorkspace }) => ({ chromeWorkspace }),
				ignoreBlocker: true,
			});
			forgetEntry(entryKey);
			await refreshList();
			toast.success(`“${name}” deleted from the catalog`);
		},
		onError: async (error, { name, released }) => {
			await refresh(entryKey);
			showLearningRefusal(
				released ? "We could not take the text from Hephaestus" : `We could not delete “${name}”`,
				error,
			);
		},
	});

	const saveOver = async (content: CatalogContent) => {
		const now = await readLatest();
		if (now === undefined) {
			toast.error("We could not save this text", { description: NO_ANSWER });
			return false;
		}
		// The admin agreed to replace a text, or to add one. If the other is true now, the page asks again.
		const found = now === null ? "GONE" : "CHANGED";
		if (found !== conflict) {
			if (now !== null) {
				await showEntry(now);
			}
			setRefused({ conflict: found, refusal: null });
			return false;
		}
		return trySave(content, now?.tag ?? null);
	};

	let pending: CatalogWrite | null = null;
	if (save.isPending || savingOver) {
		pending = "SAVE";
	} else if (keep.isPending) {
		pending = "KEEP";
	} else if (reset.isPending) {
		pending = "RESET";
	} else if (isOffering) {
		pending = "OFFER";
	}

	return (
		<CatalogEntryPage
			back={<PageBack parent={{ path: CATALOG, name: PAGE_LABELS["instance-learning-catalog"] }} />}
			state={state}
			kindText={kindText(entry?.type)}
			look={look}
			entryLink={({ key }) => <Link to="/admin/learning-catalog/$key" params={{ key }} />}
			pending={pending}
			conflict={conflict}
			refusal={refused.refusal}
			onSave={trySave}
			onSaveOver={async (content) => {
				setSavingOver(true);
				return saveOver(content).finally(() => setSavingOver(false));
			}}
			onLoadLatest={async () => {
				const now = await readLatest();
				if (now === undefined) {
					toast.error("We could not load the text", { description: NO_ANSWER });
					return false;
				}
				if (now === null) {
					setRefused({ conflict: "GONE", refusal: null });
					return false;
				}
				await showEntry(now);
				// Their text can name an entry that this page has not read yet.
				await refreshList();
				setRefused(NOT_REFUSED);
				return true;
			}}
			onKeep={(tag) => keep.mutate({ path, tag })}
			onReset={(asked) => reset.mutate({ path, ...asked })}
			onSetOffered={({ name, tag }, offered) => setOffered({ key: entryKey, name, tag }, offered)}
		/>
	);
}

const NO_ANSWER = "We could not read what the server has now. Your text is still here. Try again.";
