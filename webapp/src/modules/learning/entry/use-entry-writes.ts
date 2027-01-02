import { useMutation } from "@tanstack/react-query";
import { useState } from "react";

import { useLearningVersionMutation as putVersionInUseMutation } from "@/api/@tanstack/react-query.gen";
import { discardLearningDraft, publishLearningDraft, saveLearningDraft } from "@/api/sdk.gen";
import type { LearningDraft, ManagedLearningEntry } from "@/api/types.gen";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

import { entryConflictOf } from "./entry-conflict";
import type { EntryManagePageProps, EntryTextWrite, PublishAnswer } from "./EntryManagePage";
import type { useEntryText } from "./use-entry-text";
import { useLearningRefresh } from "./use-managed-entries";

type TextWrite = "SAVE" | "PUBLISH";

const WRITE_FAILED: Record<TextWrite, string> = {
	SAVE: "We could not save the draft",
	PUBLISH: "We could not publish this text",
};

/** Saves, publishes and discards the draft of one entry, and puts one of its versions in use. */
export function useEntryWrites(
	path: { workspaceSlug: string; key: string },
	{ showDraft, showInUse, showWithoutDraft, readLatest }: ReturnType<typeof useEntryText>,
) {
	const { refresh, reportRefusal } = useLearningRefresh(path.workspaceSlug);
	const [refused, setRefused] =
		useState<Pick<EntryManagePageProps, "conflict" | "refusal">>(NOT_REFUSED);

	const refuse = (write: TextWrite) => (error: unknown) => {
		const conflict = entryConflictOf(error);
		if (conflict !== null) {
			setRefused({ conflict, refusal: null });
		} else if (problemStatusOf(error) === 400) {
			setRefused({ conflict: null, refusal: { write, reason: problemDetailOf(error) } });
		} else {
			toast.error(WRITE_FAILED[write], { description: problemDetailOf(error) });
		}
	};

	const save = useMutation({
		mutationFn: async ({ content: text, ...read }: EntryTextWrite) => {
			const { placeHidden = false, ...content } = text;
			const { data } = await saveLearningDraft({
				path,
				body: { ...read, placeHidden, content },
				throwOnError: true,
			});
			return data;
		},
		onSuccess: async (draft) => {
			await showDraft(draft);
			setRefused(NOT_REFUSED);
			void refresh();
		},
		onError: refuse("SAVE"),
	});
	const trySave = async (write: EntryTextWrite): Promise<LearningDraft | null> =>
		save.mutateAsync(write).catch(() => null);

	const publish = useMutation({
		mutationFn: async (expectedRevision: number) => {
			const { data } = await publishLearningDraft({
				path,
				body: { expectedRevision },
				throwOnError: true,
			});
			return data;
		},
		onSuccess: async (entry) => {
			await showInUse(entry, { endsDraft: true });
			setRefused(NOT_REFUSED);
			void refresh();
			toast.success("Published", {
				description:
					entry.state === "ARCHIVED"
						? "Members see it on Learning after you restore it."
						: "Members see this text now.",
			});
		},
		onError: refuse("PUBLISH"),
	});
	// A publication can save first, and a save over theirs reads first. Each is one write for the page.
	const [running, setRunning] = useState<TextWrite | null>(null);
	const asOneWrite = async <TAnswer>(write: TextWrite, steps: () => Promise<TAnswer>) => {
		setRunning(write);
		return steps().finally(() => setRunning(null));
	};

	const discard = useMutation({
		mutationFn: async (expectedRevision: number) =>
			discardLearningDraft({ path, query: { expectedRevision }, throwOnError: true }),
		onSuccess: async () => {
			await showWithoutDraft();
			setRefused(NOT_REFUSED);
			void refresh();
		},
		onError: reportRefusal("We could not discard the draft"),
	});

	const choose = useMutation({
		...putVersionInUseMutation(),
		onSuccess: async (entry) => {
			await showInUse(entry, { endsDraft: false });
			await refresh();
			toast.success(`Version ${entry.version} is in use`);
		},
		onError: async (error, { path: { number } }) =>
			reportRefusal(`We could not put version ${number} in use`)(error),
	});

	const publishText = async ({
		changes,
		...write
	}: EntryTextWrite & { changes: boolean }): Promise<PublishAnswer> => {
		const saved = changes ? await trySave(write) : null;
		if (changes && saved === null) {
			return "REFUSED";
		}
		const revision = saved?.revision ?? write.expectedRevision;
		if (revision === null) {
			return "REFUSED";
		}
		return publish
			.mutateAsync(revision)
			.then((): PublishAnswer => "PUBLISHED")
			.catch(() => (saved === null ? "REFUSED" : "SAVED"));
	};

	const saveOver = async (content: EntryTextWrite["content"]) => {
		const now = await readLatest();
		if (now === null) {
			toast.error(WRITE_FAILED.SAVE, { description: NO_ANSWER });
			return false;
		}
		const saved = await trySave({ content, ...now });
		return saved !== null;
	};

	let pending: TextWrite | "DISCARD" | null = null;
	if (running !== null) {
		pending = running;
	} else if (save.isPending) {
		pending = "SAVE";
	} else if (discard.isPending) {
		pending = "DISCARD";
	}

	return {
		...refused,
		pending,
		pendingVersion: choose.isPending ? choose.variables.path.number : null,
		onSaveDraft: async (write: EntryTextWrite) => (await trySave(write)) !== null,
		onPublish: async (write: EntryTextWrite & { changes: boolean }) =>
			asOneWrite("PUBLISH", async () => publishText(write)),
		onDiscardDraft: async (expectedRevision: number) =>
			discard
				.mutateAsync(expectedRevision)
				.then(() => true)
				.catch(() => false),
		onSaveOver: async (content: EntryTextWrite["content"]) =>
			asOneWrite("SAVE", async () => saveOver(content)),
		onLoadLatest: async () => {
			if ((await readLatest()) === null) {
				toast.error("We could not load the text", { description: NO_ANSWER });
				return false;
			}
			setRefused(NOT_REFUSED);
			return true;
		},
		onUseVersion: ({ number }: { number: number }, { currentVersion }: ManagedLearningEntry) => {
			if (currentVersion !== null) {
				choose.mutate({ path: { ...path, number }, body: { currentVersion } });
			}
		},
	};
}

const NOT_REFUSED = { conflict: null, refusal: null };
const NO_ANSWER = "We could not read what the server has now. Your text is still here. Try again.";
