import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { loginProvider } from "@/integrations/login";

import {
	getSlackUserPreferencesOptions,
	getSlackUserPreferencesQueryKey,
	revokeSlackPersonalContextMutation,
	updateSlackUserPreferencesMutation,
} from "@/api/@tanstack/react-query.gen";
import type { SlackUserPreferences, WorkspaceSlackPreferences } from "@/api/types.gen";
import type { SlackPreferencesSectionProps } from "@/areas/accounts/settings/SlackPreferencesSection";
import { filedUnder, pathString, usePendingMutationIds } from "@/hooks/use-pending-mutation-ids";
import { panelState, readInFlight } from "@/lib/panel-state";
import { problemDetailOf, problemIsRetryable, problemStatusOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";
import { useAuth } from "@/runtime/auth/AuthContext";
import { retryQuery } from "@/runtime/tanstack-query/query-defaults";

import { useConnectedAccounts } from "./use-connected-accounts";

/** Every Slack preference write, whichever workspace it changes. */
const SLACK_PREFERENCE_WRITE_KEY = ["updateSlackUserPreferences"];
/** Every withdrawal of a personal-context grant, whichever workspace it changes. */
const SLACK_CONTEXT_WRITE_KEY = ["slackPersonalContext"];

/**
 * The Slack preferences with one workspace's row changed. A write puts in only the choice it saved: its
 * answer can be older than the row's other choice, and only a read supplies the revision.
 */
function withSlackChange(
	current: SlackUserPreferences,
	workspaceSlug: string,
	change: Partial<WorkspaceSlackPreferences>,
): SlackUserPreferences {
	return {
		workspaces: current.workspaces.map((workspace) =>
			workspace.workspaceSlug === workspaceSlug ? { ...workspace, ...change } : workspace,
		),
	};
}

/** Without its revision, no choice of a workspace can be turned on until a read supplies the next one. */
const NO_SLACK_REVISION = { bindingRevision: undefined };

/** The Slack preferences after a withdrawn grant, which the server answers with no body. */
function withoutSlackGrant(
	current: SlackUserPreferences,
	workspaceSlug: string,
): SlackUserPreferences {
	const { workspaces } = withSlackChange(current, workspaceSlug, NO_SLACK_REVISION);
	return {
		workspaces: workspaces.map((workspace) =>
			workspace.workspaceSlug === workspaceSlug
				? {
						...workspace,
						personalContext: {
							granted: false,
							termsVersion: workspace.personalContext.termsVersion,
						},
					}
				: workspace,
		),
	};
}

function slackPreferenceWorkspaceOf(variables: unknown): string | undefined {
	return pathString(variables, "workspaceSlug");
}

/** What Hephaestus may read of the person's Slack messages, for each workspace. */
export function useSlackPreferences(returnTo: string): SlackPreferencesSectionProps {
	const queryClient = useQueryClient();
	const { linkAccount } = useAuth();
	const { linkedIdentitiesQuery, identityProvidersQuery } = useConnectedAccounts();
	const slackPreferencesQueryKey = getSlackUserPreferencesQueryKey({});
	const [changedSlackWorkspaces, setChangedSlackWorkspaces] = useState<ReadonlySet<string>>(
		new Set(),
	);
	const markSlackConflict = (slug: string, changed: boolean) => {
		setChangedSlackWorkspaces((current) => {
			const next = new Set(current);
			if (changed) {
				next.add(slug);
			} else {
				next.delete(slug);
			}
			return next;
		});
	};
	const refreshSlackPreferences = async () =>
		queryClient.invalidateQueries({ queryKey: slackPreferencesQueryKey });
	const reloadAfterSlackConflict = async (slug: string) => {
		// Before the read, and in the cache: the workspace's choice cannot send the rejected
		// revision again, and a write to another workspace cannot bring it back.
		queryClient.setQueryData<SlackUserPreferences>(
			slackPreferencesQueryKey,
			(current) => current && withSlackChange(current, slug, NO_SLACK_REVISION),
		);
		markSlackConflict(slug, true);
		await refreshSlackPreferences();
	};
	const updateSlackPreferencesMutation = useMutation({
		...filedUnder(SLACK_PREFERENCE_WRITE_KEY, updateSlackUserPreferencesMutation()),
		retry: false,
		onMutate: ({ path }) => markSlackConflict(path.workspaceSlug, false),
		onSuccess: ({ channelMessagesAllowed }, { path }) => {
			queryClient.setQueryData<SlackUserPreferences>(
				slackPreferencesQueryKey,
				(current) =>
					current && withSlackChange(current, path.workspaceSlug, { channelMessagesAllowed }),
			);
			toast.success(
				channelMessagesAllowed === true
					? "Slack channel-message use is on."
					: "Slack channel-message use is off.",
			);
			// Not awaited: the write is over, so the person can already take the choice back.
			void refreshSlackPreferences();
		},
		onError: async (error, { path, body }) => {
			if (problemStatusOf(error) === 409 && body.channelMessagesAllowed) {
				await reloadAfterSlackConflict(path.workspaceSlug);
				return;
			}
			toast.error(problemDetailOf(error, "We could not update your Slack preferences. Try again."));
			if (problemStatusOf(error) === 404 || problemStatusOf(error) === 409) {
				await refreshSlackPreferences();
			}
		},
	});
	const updatingSlackWorkspaceSlugs = usePendingMutationIds(
		SLACK_PREFERENCE_WRITE_KEY,
		slackPreferenceWorkspaceOf,
	);

	const [slackContextErrors, setSlackContextErrors] = useState<ReadonlyMap<string, unknown>>(
		new Map(),
	);
	const settleSlackContext = (workspaceSlug: string, error?: unknown) => {
		setSlackContextErrors((current) => {
			const next = new Map(current);
			if (error === undefined) {
				next.delete(workspaceSlug);
			} else {
				next.set(workspaceSlug, error);
			}
			return next;
		});
	};
	const revokeSlackContextMutation = useMutation({
		...filedUnder(SLACK_CONTEXT_WRITE_KEY, revokeSlackPersonalContextMutation()),
		retry: false,
		onMutate: ({ path }) => {
			markSlackConflict(path.workspaceSlug, false);
			settleSlackContext(path.workspaceSlug);
		},
		// The grant is gone, whatever the read after it does.
		onSuccess: async (_answer, { path }) => {
			queryClient.setQueryData<SlackUserPreferences>(
				slackPreferencesQueryKey,
				(current) => current && withoutSlackGrant(current, path.workspaceSlug),
			);
			// The field goes with the grant, so the answer shows here.
			toast.success("Your personal context in Slack DMs is off.");
			await refreshSlackPreferences();
		},
		onError: async (error, { path }) => {
			settleSlackContext(path.workspaceSlug, error);
			if (problemStatusOf(error) === 404) {
				await refreshSlackPreferences();
			}
		},
	});
	const slackContextPendingSlugs = usePendingMutationIds(
		SLACK_CONTEXT_WRITE_KEY,
		slackPreferenceWorkspaceOf,
	);
	const slackContextWriting = (workspaceSlug: string) =>
		queryClient.isMutating({
			mutationKey: SLACK_CONTEXT_WRITE_KEY,
			predicate: ({ state }) => slackPreferenceWorkspaceOf(state.variables) === workspaceSlug,
		}) > 0;

	const slackProvider = identityProvidersQuery.data?.find(
		(provider) =>
			loginProvider(provider.providerType).slackSettings && hasText(provider.registrationId),
	);
	const slackIdentity = linkedIdentitiesQuery.data?.find(
		(identity) => loginProvider(identity.providerType).slackSettings,
	);
	const slackPreferencesQuery = useQuery({
		...getSlackUserPreferencesOptions({}),
		retry: (failureCount, error) => failureCount < 1 && retryQuery(failureCount, error),
	});

	return {
		workspaces:
			slackPreferencesQuery.isError && !problemIsRetryable(slackPreferencesQuery.error)
				? []
				: (slackPreferencesQuery.data?.workspaces ?? []),
		changedWorkspaceSlugs: changedSlackWorkspaces,
		isSlackLinked: Boolean(slackIdentity),
		canConnectSlack: Boolean(slackProvider?.registrationId),
		onConnectSlack: () => {
			if (hasText(slackProvider?.registrationId)) {
				linkAccount(slackProvider.registrationId, returnTo);
			}
		},
		// One write per workspace at a time; another workspace's write never holds this one up.
		onToggleChannelMessages: (workspaceSlug, channelMessagesAllowed, bindingRevision) => {
			if (channelMessagesAllowed && !hasText(bindingRevision)) {
				return;
			}
			const writing = queryClient.isMutating({
				mutationKey: SLACK_PREFERENCE_WRITE_KEY,
				predicate: ({ state }) => slackPreferenceWorkspaceOf(state.variables) === workspaceSlug,
			});
			if (writing === 0) {
				updateSlackPreferencesMutation.mutate({
					path: { workspaceSlug },
					body: channelMessagesAllowed
						? { channelMessagesAllowed, bindingRevision }
						: { channelMessagesAllowed },
				});
			}
		},
		updatingWorkspaceSlugs: updatingSlackWorkspaceSlugs,
		onRevokePersonalContext: (workspaceSlug) => {
			if (!slackContextWriting(workspaceSlug)) {
				revokeSlackContextMutation.mutate({ path: { workspaceSlug } });
			}
		},
		personalContextPendingSlugs: slackContextPendingSlugs,
		personalContextErrors: slackContextErrors,
		state:
			linkedIdentitiesQuery.isPending || identityProvidersQuery.isPending
				? { status: "loading" }
				: panelState(slackPreferencesQuery, () => ({
						status: "ready" as const,
						pending: readInFlight(slackPreferencesQuery),
						onReload: () => {
							void slackPreferencesQuery.refetch({ cancelRefetch: false });
						},
					})),
	};
}
