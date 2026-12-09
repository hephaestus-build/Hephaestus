import { type UseQueryResult, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { toast } from "@/lib/toast";

import { updatePublicActivity } from "@tumaet/hephaestus-sdk/generated/sdk.gen";
import type {
	UpdatePublicActivityData,
	UpdateWorkspacePublicActivityRequest,
	Workspace,
} from "@tumaet/hephaestus-sdk/generated/types.gen";
import {
	getPublicActivityPolicyOptions,
	getWorkspacePublicActivitySettingsOptions,
	getWorkspacePublicActivitySettingsQueryKey,
	listHiddenContributorsOptions,
	listHiddenContributorsQueryKey,
	listWorkspacesQueryKey,
	updatePublicActivityObjectionMutation,
} from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import type { WorkspaceHiddenPeopleState } from "@/components/admin/settings/WorkspaceHiddenPeopleSettings";
import type {
	PublicActivityChange,
	WorkspacePublicActivityState,
} from "@/components/admin/settings/WorkspacePublicActivitySettings";
import { combineReadFailures, panelState } from "@/components/common/panel-state";
import { queryErrorIsRetryable } from "@/components/common/QueryErrorAlert";
import { useRetryView } from "@/components/common/use-retry-view";
import { problemDetailOf } from "@/lib/problem-detail";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { MEMBER_VISIBILITY_READS } from "@/runtime/tanstack-query/member-visibility-reads";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/**
 * A workspace's public activity page as its admin settings show it: whether it is on, whether search
 * engines may list it, whether it names contributors without an account, and the three changes.
 * Beside it, the hidden
 * people an admin can show again, since showing one again is a public activity objection taken back.
 * `live` is the server-computed publication status from the workspace list.
 * An instance administrator outside that list reads the existing instance policy instead.
 */
export function useWorkspacePublicActivity({
	workspaceSlug,
	live,
	workspaceStatus,
}: {
	workspaceSlug: string | undefined;
	live: boolean | undefined;
	workspaceStatus?: Workspace["status"];
}) {
	const queryClient = useQueryClient();
	const policyOptions = getPublicActivityPolicyOptions();
	const policyQuery = useQuery({
		...policyOptions,
		enabled: workspaceSlug !== undefined && live === undefined && workspaceStatus !== undefined,
	});
	useQueryReadRefusal(policyOptions.queryKey, policyQuery.isError, policyQuery.error);
	const publicationPolicy = lastRead(policyQuery);
	const path = { workspaceSlug: workspaceSlug ?? "" };
	const settingsOptions = getWorkspacePublicActivitySettingsOptions({ path });
	const settings = useQuery({ ...settingsOptions, enabled: workspaceSlug !== undefined });
	useQueryReadRefusal(settingsOptions.queryKey, settings.isError, settings.error);
	const current = lastRead(settings);
	const hiddenContributorsOptions = listHiddenContributorsOptions({ path });
	const hiddenContributors = useQuery({
		...hiddenContributorsOptions,
		enabled: workspaceSlug !== undefined,
	});
	useQueryReadRefusal(
		hiddenContributorsOptions.queryKey,
		hiddenContributors.isError,
		hiddenContributors.error,
	);
	// Each write names, and refreshes, the workspace it was submitted for: the reply can arrive after
	// the admin has moved to another workspace.
	const showAgain = useMutation({
		...updatePublicActivityObjectionMutation(),
		onSuccess: (_data, { path: { workspaceSlug: submitted } }) => {
			const workspace = { path: { workspaceSlug: submitted } };
			void queryClient.invalidateQueries({ queryKey: listHiddenContributorsQueryKey(workspace) });
			void invalidateWorkspaceReads(queryClient, submitted, MEMBER_VISIBILITY_READS);
			toast.success("Shown in activity again", { description: inWorkspace(submitted) });
		},
		onError: (error, { path: { workspaceSlug: submitted } }) =>
			toast.error(problemDetailOf(error, "We could not show this person again. Try again."), {
				description: inWorkspace(submitted),
			}),
	});
	const update = useMutation({
		mutationFn: async ({
			body,
			path: submitted,
		}: Pick<UpdatePublicActivityData, "body" | "path"> & { change: PublicActivityChange }) => {
			const { data } = await updatePublicActivity({ body, path: submitted, throwOnError: true });
			return data;
		},
		onSuccess: async (_data, { path: submitted, body }) => {
			// The list carries the publication status.
			void queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() });
			announce(body, submitted.workspaceSlug);
			// The saved settings reach the page only through a fresh read, so a read that is refused
			// by the time the change returns stays refused.
			await queryClient.invalidateQueries({
				queryKey: getWorkspacePublicActivitySettingsQueryKey({ path: submitted }),
			});
		},
		onError: (error, { path: submitted }) => {
			void queryClient.invalidateQueries({
				queryKey: getWorkspacePublicActivitySettingsQueryKey({ path: submitted }),
			});
			toast.error(
				problemDetailOf(error, "We could not change the public activity page. Try again."),
				{ description: inWorkspace(submitted.workspaceSlug) },
			);
		},
	});

	const change = (requested: PublicActivityChange, patch: UpdateWorkspacePublicActivityRequest) => {
		if (current.data === undefined) {
			return;
		}
		update.mutate({
			change: requested,
			path,
			body: patch,
		});
	};

	// A failed background read keeps the last restoration controls only while it can be retried.
	const contributors = lastRead(hiddenContributors);
	const hiddenPeopleState: WorkspaceHiddenPeopleState =
		contributors.data === undefined
			? panelState(hiddenContributors, (people) => ({ status: "ready" as const, people }))
			: {
					status: "ready" as const,
					people: contributors.data,
					refreshFailure: contributors.refreshFailure,
				};

	const publication =
		live ??
		(publicationPolicy.data !== undefined &&
		current.data !== undefined &&
		workspaceStatus !== undefined
			? publicationPolicy.data.allowed && workspaceStatus === "ACTIVE" && current.data.enabled
			: undefined);
	// A save in flight is not a read, so a held view always shows the save as it is now.
	const savePending =
		update.isPending && update.variables.path.workspaceSlug === workspaceSlug
			? update.variables.change
			: undefined;
	let state: WorkspacePublicActivityState;
	let failure;
	if (current.data !== undefined && publication !== undefined) {
		failure =
			current.refreshFailure ?? (live === undefined ? publicationPolicy.refreshFailure : undefined);
		state = {
			status: "ready",
			enabled: current.data.enabled,
			allowSearchEngines: current.data.allowSearchEngines,
			contributorsWithoutAccount: current.data.contributorsWithoutAccount,
			live: publication,
			pending: savePending,
		};
	} else {
		failure = combineReadFailures(
			[settings, live === undefined ? policyQuery : undefined],
			(problem) => !queryErrorIsRetryable(problem),
		);
		state = failure ?? { status: "loading" };
	}
	const { view, failure: retry } = useRetryView(workspaceSlug, state, failure);
	return {
		state:
			view.status === "ready"
				? { ...view, pending: savePending, refreshFailure: retry }
				: (retry ?? view),
		onEnabledChange: (publicActivityEnabled: boolean) =>
			change("enabled", { publicActivityEnabled }),
		onSearchEnginesChange: (allowSearchEngines: boolean) =>
			change("search-engines", { allowSearchEngines }),
		onContributorsWithoutAccountChange: (contributorsWithoutAccount: boolean) =>
			change("contributors-without-account", { contributorsWithoutAccount }),
		hiddenPeople: {
			state: hiddenPeopleState,
			restoring: showAgain.isPending ? showAgain.variables.path.userId : undefined,
			onShowAgain: (userId: number) =>
				showAgain.mutate({ path: { ...path, userId }, query: { hidden: false } }),
		},
	};
}

/**
 * What the settings may show from a read. A retryable failed refresh keeps the last answer with the
 * failure beside it. A refusal, or a read that never succeeded, shows nothing.
 */
function lastRead<TData, TError>(query: UseQueryResult<TData, TError>) {
	if (query.isRefetchError && queryErrorIsRetryable(query.error)) {
		return {
			data: query.data,
			refreshFailure: combineReadFailures([query]),
		};
	}
	return { data: query.isError ? undefined : query.data };
}

/** Which workspace a notification is about, since the admin may be looking at another one by then. */
function inWorkspace(workspaceSlug: string): string {
	return `In workspace ${workspaceSlug}.`;
}

/** Says what was saved: whether the page is public is the workspace list's to tell, after this. */
function announce(
	{ publicActivityEnabled }: UpdateWorkspacePublicActivityRequest,
	workspaceSlug: string,
) {
	if (publicActivityEnabled !== false) {
		toast.success("Public activity settings saved", { description: inWorkspace(workspaceSlug) });
		return;
	}
	toast.success("The public activity page is off", {
		description: `${inWorkspace(workspaceSlug)} Visitors see the change when they load the page again.`,
	});
}
