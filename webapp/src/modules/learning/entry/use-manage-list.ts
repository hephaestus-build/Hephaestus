import { useMutation } from "@tanstack/react-query";
import { useNavigate, useRouter } from "@tanstack/react-router";

import { createLearningEntryMutation } from "@/api/@tanstack/react-query.gen";
import { lastReadState, readRetry } from "@/lib/panel-state";

import { manageEntryLink } from "./entry-links";
import { typeNoun } from "./entry-words";
import type { ManageListPageProps } from "./ManageList";
import { useEntryActions } from "./use-entry-actions";
import { useLearningRefresh, useManagedEntries } from "./use-managed-entries";
import { firstText } from "./what-helps";

/** What each list of Learning > Manage reads and writes. The route adds the links, and the search, which the address keeps. */
export function useManageList(
	workspaceSlug: string,
): Omit<ManageListPageProps, "search" | "onSearchChange" | "releasesLink" | "catalogLink"> {
	const path = { workspaceSlug };
	const navigate = useNavigate();
	const router = useRouter();
	const read = useManagedEntries(workspaceSlug);
	const { refresh, reportRefusal } = useLearningRefresh(workspaceSlug);
	const { pendingKeys, onSetState, onSetLinks, onDelete } = useEntryActions(workspaceSlug);
	const create = useMutation({
		...createLearningEntryMutation(),
		onSuccess: refresh,
		onError: async (error, { body }) =>
			reportRefusal(`We could not create the ${typeNoun(body.type)}`)(error),
	});
	return {
		state: lastReadState(read, (entries) => ({
			status: "ready" as const,
			entries,
			refreshFailure: read.isError ? { error: read.error, ...readRetry(read) } : undefined,
		})),
		pendingKeys,
		creating: create.isPending,
		entryLink: manageEntryLink(workspaceSlug),
		onCreate: async ({ type, key, name, helpsWith }) => {
			const askedOn = router.latestLocation.pathname;
			const created = await create
				.mutateAsync({
					path,
					body: { type, key, helpsWith, icon: null, color: null, content: firstText(type, name) },
				})
				.then(() => true)
				.catch(() => false);
			// An admin who went elsewhere before the answer stays there.
			if (created && router.latestLocation.pathname === askedOn) {
				await navigate({ to: PAGES[type], params: { workspaceSlug, key } });
			}
			return created;
		},
		onSetHelpsWith: async (entry, change) => onSetLinks(entry, "helpsWith", change),
		onSetState,
		onDelete,
	};
}

const OUTCOME = "/w/$workspaceSlug/admin/learning/outcomes/$key";
const ACTIVITY = "/w/$workspaceSlug/admin/learning/activities/$key";
const RESOURCE = "/w/$workspaceSlug/admin/learning/resources/$key";
const PAGES = {
	COMPETENCY: OUTCOME,
	LEARNING_OUTCOME: OUTCOME,
	ACTIVITY,
	PRACTICE: RESOURCE,
	GUIDE: RESOURCE,
	EXAMPLE: RESOURCE,
	CASE: RESOURCE,
} as const;
