import { keepPreviousData, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	getLearningDraftOptions,
	getLearningDraftQueryKey,
	getLearningVersionOptions,
	getLearningVersionQueryKey,
	listManagedEntriesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type {
	LearningDraft,
	LearningEntry,
	LearningKind,
	LearningVersionText,
	ManagedLearningEntry,
} from "@/api/types.gen";
import { combineReadFailures } from "@/lib/panel-state";

import type { EditableText } from "./entry-text";
import type { EntryManagePageProps, EntryTextWrite } from "./EntryManagePage";
import { useLearningRefresh, useManagedEntries } from "./use-managed-entries";

const contentOf = ({
	name,
	summary,
	page,
	pictures,
	doneWhen,
	minutes,
	source,
	webAddress,
	place,
	placeHidden,
}: EditableText): EditableText => ({
	name,
	summary,
	page,
	pictures,
	doneWhen,
	minutes,
	source,
	webAddress,
	place,
	placeHidden,
});
const draftInfoOf = ({ revision, updatedAt, updatedBy }: LearningDraft) => ({
	revision,
	updatedAt,
	updatedBy,
});

/** What the page shows an admin: the entry with the draft or the version that the text on the screen is. */
function shownText(
	entry: ManagedLearningEntry,
	draft: LearningDraft | undefined,
	version: LearningVersionText | undefined,
): { entry: ManagedLearningEntry; content: EditableText } | undefined {
	const asDraft = draft && {
		entry: { ...entry, draft: draftInfoOf(draft) },
		content: contentOf(draft),
	};
	const asVersion = version && {
		entry: { ...entry, draft: null, currentVersion: version.number },
		content: contentOf(version),
	};
	// While the text that the list names is on its way, the one on the screen stays: the admin may be
	// writing in it. A save names what it came from, so the server refuses it if that is no longer true.
	return entry.draft === null ? (asVersion ?? asDraft) : (asDraft ?? asVersion);
}

/** No entry of this kind has the key: somebody deleted it, or the address is wrong. */
const NO_SUCH_ENTRY = { status: 404, title: "Not Found" };

/** The text of one entry that an admin edits: its draft, or else the version that members see. */
export function useEntryText(workspaceSlug: string, key: string, kind: LearningKind) {
	const queryClient = useQueryClient();
	const { refresh } = useLearningRefresh(workspaceSlug);
	const path = { workspaceSlug, key };
	const list = useManagedEntries(workspaceSlug);
	const listed = list.data?.find((entry) => entry.key === key && entry.kind === kind);
	const number = listed?.currentVersion ?? null;
	const readsDraft = listed !== undefined && listed.draft !== null;
	const readsVersion = listed !== undefined && !readsDraft && number !== null;
	const draft = useQuery({ ...getLearningDraftOptions({ path }), enabled: readsDraft });
	const version = useQuery({
		...getLearningVersionOptions({ path: { ...path, number: number ?? 0 } }),
		enabled: readsVersion,
		placeholderData: keepPreviousData,
	});

	const failed = combineReadFailures([
		list,
		readsDraft ? draft : undefined,
		readsVersion ? version : undefined,
	]);
	// A draft that is gone answers 404 until the list says so. A retry reads both.
	const retry = () => {
		void refresh();
	};
	const failure = failed && { ...failed, onRetry: retry };
	const shown = listed && shownText(listed, draft.data, version.data);

	let state: EntryManagePageProps["state"];
	if (shown !== undefined) {
		state = { status: "ready", ...shown, refreshFailure: failure };
	} else if (failure !== undefined) {
		state = failure;
	} else if (list.isSuccess && listed === undefined) {
		state = {
			status: "error",
			error: NO_SUCH_ENTRY,
			pending: false,
			onRetry: retry,
		};
	} else {
		state = { status: "loading" };
	}

	const listKey = listManagedEntriesQueryKey({ path: { workspaceSlug } });
	const updateListed = (change: (entry: ManagedLearningEntry) => Partial<ManagedLearningEntry>) =>
		queryClient.setQueryData<ManagedLearningEntry[]>(listKey, (entries) =>
			entries?.map((entry) => (entry.key === key ? { ...entry, ...change(entry) } : entry)),
		);
	/** A read that started before an answer would put the old text back. */
	const stopReads = async () =>
		Promise.all([
			queryClient.cancelQueries({ queryKey: listKey }),
			queryClient.cancelQueries({ queryKey: getLearningDraftQueryKey({ path }) }),
		]);
	/** A draft that ended must not show when somebody starts the next one. */
	const forgetDraft = () =>
		queryClient.removeQueries({ queryKey: getLearningDraftQueryKey({ path }) });
	const readVersion = async (wanted: number) =>
		queryClient.query(getLearningVersionOptions({ path: { ...path, number: wanted } }));

	return {
		state,
		entries: list.data ?? [],
		refresh,
		/** Shows a draft that the server answered, before the next read of the list. */
		showDraft: async (saved: LearningDraft) => {
			await stopReads();
			queryClient.setQueryData(getLearningDraftQueryKey({ path }), saved);
			updateListed(({ currentVersion }) => ({
				draft: draftInfoOf(saved),
				...(currentVersion === null && { name: saved.name }),
			}));
		},
		/** Shows the version that the server put in use. A publication ends the draft. */
		showInUse: async (entry: LearningEntry, { endsDraft }: { endsDraft: boolean }) => {
			await stopReads();
			queryClient.setQueryData<LearningVersionText>(
				getLearningVersionQueryKey({ path: { ...path, number: entry.version } }),
				{ ...contentOf(entry), number: entry.version, placeHidden: entry.placeHidden },
			);
			updateListed(() => ({
				currentVersion: entry.version,
				name: entry.name,
				state: entry.state,
				...(endsDraft && { draft: null }),
			}));
			if (endsDraft) {
				forgetDraft();
			}
		},
		/** Shows the version in use in place of a draft that the admin discarded. */
		showWithoutDraft: async () => {
			if (number !== null) {
				await readVersion(number).catch(() => undefined);
			}
			await stopReads();
			updateListed(() => ({ draft: null }));
			forgetDraft();
		},
		/** Reads what the server has now, and answers what a save over it names, or `null` without an answer. */
		readLatest: async (): Promise<Omit<EntryTextWrite, "content"> | null> => {
			const latest = await list.refetch();
			const now = latest.isSuccess ? latest.data.find((entry) => entry.key === key) : undefined;
			if (now === undefined) {
				return null;
			}
			const text =
				now.draft === null
					? readVersion(now.currentVersion ?? 0).then(() => ({
							expectedRevision: null,
							currentVersion: now.currentVersion,
						}))
					: queryClient
							.query({ ...getLearningDraftOptions({ path }), staleTime: 0 })
							.then(({ revision }) => ({ expectedRevision: revision, currentVersion: null }));
			return text.catch(() => null);
		},
	};
}
