import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { SlackConsentTarget } from "@/areas/connections/admin/integrations/slack-channels/consent-terms";
import { syncPollInterval } from "@/areas/connections/lib/sync-poll";
import { combineReadFailures, panelState, readRetry } from "@/lib/panel-state";
import { toast } from "@/lib/toast";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";

import {
	createConnectionMutation,
	disconnectConnectionMutation,
	getIntegrationCatalogOptions,
	getSlackScopesOptions,
	listSlackChannelCandidatesOptions,
	listSlackChannelConsentEventsQueryKey,
	listSlackChannelsOptions,
	listSlackOptOutsOptions,
	registerSlackChannelMutation,
	updateSlackChannelConsentMutation,
} from "@/api/@tanstack/react-query.gen";

import type { SlackOptOutsCardProps } from "@/areas/connections/admin/integrations/SlackOptOutsCard";
import type { WorkspaceSlackChannelsSettingsProps } from "@/areas/connections/admin/integrations/WorkspaceSlackChannelsSettings";
import type { WorkspaceSlackConnectionSettingsProps } from "@/areas/connections/admin/integrations/WorkspaceSlackConnectionSettings";
import { useConnectionSync } from "@/areas/connections/hooks/use-connection-sync";
import { useSlackConsentHistory } from "@/areas/connections/hooks/use-slack-consent-history";
import {
	type DisconnectTarget,
	disconnectTargetOf,
} from "@/areas/connections/lib/disconnect-target";
import { liveConnectionId, selectedConnection } from "@/areas/connections/lib/live-connection";
import { problemIsRetryable, problemDetailOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** @param confirmsConnect the page opened with the answer to a connect, so it reads the connection again. */
export function useSlackIntegration(
	workspaceSlug: string,
	{
		confirmsConnect = false,
		connectionId: selectedId,
	}: { confirmsConnect?: boolean; connectionId?: number } = {},
) {
	const queryClient = useQueryClient();

	const catalogQueryOptions = getIntegrationCatalogOptions({ path: { workspaceSlug } });
	const catalogQuery = useQuery({
		...catalogQueryOptions,
		// The menu reads this list too, and an answer that is still fresh would otherwise stop the read below.
		refetchOnMount: confirmsConnect ? "always" : true,
	});
	useQueryReadRefusal(catalogQueryOptions.queryKey, catalogQuery.isError, catalogQuery.error);
	// A failed refresh that can be retried keeps the connection this key last read, and what is open on
	// it, beside the failure. A refusal withdraws it at once, before its entry is evicted, so nothing
	// the connection owns stays actionable.
	const connectionRetained = catalogQuery.isRefetchError && problemIsRetryable(catalogQuery.error);
	const catalog = !catalogQuery.isError || connectionRetained ? catalogQuery.data : undefined;
	const entry = selectedConnection(catalog, selectedId, (e) => e.kind === "SLACK");
	const connectionId = liveConnectionId(entry);
	const hasConnection = connectionId !== undefined;
	// The server refuses each action on Slack while the instance has it turned off.
	const isConnectionActive =
		hasConnection &&
		entry?.connectionState === "ACTIVE" &&
		entry.credentialsStored &&
		entry.noActionReason !== "NOT_ENABLED";

	const { isLoading, error: loadError } = catalogQuery;
	const loadFailure = combineReadFailures([catalogQuery]);

	const sync = useConnectionSync({
		workspaceSlug,
		connectionId,
		isConnectionActive,
		nextAction: entry?.nextAction,
		connectionReads: [catalogQuery],
		entry,
		expectedClassKeys: ["messages"],
	});

	// Slack answers this from the token itself. A failed read claims nothing, also over an earlier answer.
	const slackScopesQuery = useQuery({
		...getSlackScopesOptions({ path: { workspaceSlug } }),
		enabled: isConnectionActive,
		refetchInterval: syncPollInterval(false),
	});

	const slackChannelsQueryOptions = listSlackChannelsOptions({ path: { workspaceSlug } });
	const slackChannelsQuery = useQuery({
		...slackChannelsQueryOptions,
		enabled: isConnectionActive,
		refetchInterval: ({ state }) =>
			syncPollInterval(
				sync.hasActiveJob ||
					(state.data?.some((channel) => channel.consentState === "ACTIVATING") ?? false),
			),
	});
	useQueryReadRefusal(
		slackChannelsQueryOptions.queryKey,
		slackChannelsQuery.isError,
		slackChannelsQuery.error,
	);
	const channels = retainedRead(slackChannelsQuery);

	const slackOptOutsQueryOptions = listSlackOptOutsOptions({ path: { workspaceSlug } });
	const slackOptOutsQuery = useQuery({
		...slackOptOutsQueryOptions,
		enabled: isConnectionActive,
		refetchInterval: syncPollInterval(false),
	});
	useQueryReadRefusal(
		slackOptOutsQueryOptions.queryKey,
		slackOptOutsQuery.isError,
		slackOptOutsQuery.error,
	);
	const optOuts = retainedRead(slackOptOutsQuery);

	// The channels Slack lists for the picker are a separate read: its failure stays in the picker,
	// and the monitored channels and the pasted-reference path do not depend on it.
	const slackChannelCandidatesQueryOptions = listSlackChannelCandidatesOptions({
		path: { workspaceSlug },
	});
	const history = useSlackConsentHistory(workspaceSlug);

	const candidatesQuery = useQuery({
		...slackChannelCandidatesQueryOptions,
		enabled: isConnectionActive,
		refetchInterval: syncPollInterval(false),
	});
	useQueryReadRefusal(
		slackChannelCandidatesQueryOptions.queryKey,
		candidatesQuery.isError,
		candidatesQuery.error,
	);

	// A channel joining or leaving the set is a change to what sync mirrors, so the ledger refreshes too.
	const invalidateSlackChannels = () => {
		void queryClient.invalidateQueries({ queryKey: slackChannelsQueryOptions.queryKey });
		void queryClient.invalidateQueries({ queryKey: slackChannelCandidatesQueryOptions.queryKey });
		sync.invalidateSyncActivity();
	};

	const registerSlackChannel = useMutation({
		...registerSlackChannelMutation(),
		onSuccess: () => {
			toast.success("Channel added");
			invalidateSlackChannels();
		},
		onError: (e) => {
			toast.error("We could not add the channel", { description: problemDetailOf(e) });
		},
	});

	const updateSlackChannelConsent = useMutation({
		...updateSlackChannelConsentMutation(),
		onSuccess: (data, variables) => {
			if (variables.body.consentState === "REVOKED") {
				toast.success("Channel removed and its data erased");
			} else if (data.consentState === "ACTIVATING") {
				toast.success("Activation requested");
			} else {
				toast.success("Channel updated");
			}
			invalidateSlackChannels();
			void queryClient.invalidateQueries({
				queryKey: listSlackChannelConsentEventsQueryKey({
					path: { workspaceSlug, slackChannelId: variables.path.slackChannelId },
				}),
			});
		},
		onError: (e, variables) => {
			if (variables.body.consentState === "REVOKED") {
				toast.error("We could not remove the channel", { description: problemDetailOf(e) });
			} else {
				toast.error("We could not update the channel", { description: problemDetailOf(e) });
			}
		},
	});

	const connect = useMutation({
		...createConnectionMutation(),
		onSuccess: (result) => {
			if (result.nextAction?.type === "REDIRECT") {
				window.location.assign(result.nextAction.url);
				// The page is unloading.
				return;
			}
			throw new Error("The answer to connecting Slack has no page to open.");
		},
		onError: (e) => {
			toast.error("We could not connect Slack", { description: problemDetailOf(e) });
		},
	});

	const disconnect = useMutation({
		...disconnectConnectionMutation(),
		onSuccess: () => {
			toast.success("Slack disconnected");
		},
		onError: (e) => {
			toast.error("We could not disconnect Slack", { description: problemDetailOf(e) });
		},
		// After an error too: the connection can have changed or ended, and a second try needs its current version.
		// The button waits for the read, so the next confirm uses its answer.
		onSettled: async () => {
			invalidateSlackChannels();
			await queryClient.invalidateQueries({ queryKey: catalogQueryOptions.queryKey });
		},
	});

	// The disconnect of a connection that Slack already removed makes the erasure of its data due now.
	const eraseRemoved = useMutation({
		...disconnectConnectionMutation(),
		onSuccess: () => {
			toast.success("Erasing the Slack data");
		},
		onError: (e) => {
			toast.error("We could not erase the Slack data", { description: problemDetailOf(e) });
		},
		// As after a disconnect: the button waits for the read, so a second try sends the current version.
		onSettled: async () =>
			queryClient.invalidateQueries({ queryKey: catalogQueryOptions.queryKey }),
	});

	// Connecting and reconnecting are one OAuth start: the server refreshes this workspace's active
	// connection when Slack returns the team it already holds.
	const startSlackOAuth = () => {
		connect.mutate({ path: { workspaceSlug }, body: { kind: "SLACK" } });
	};

	const handleRegisterChannel = async ({
		slackChannelId,
		channelName,
	}: {
		slackChannelId: string;
		channelName?: string;
	}) => {
		await registerSlackChannel.mutateAsync({
			path: { workspaceSlug },
			body: { slackChannelId, channelName },
		});
	};

	const handleUpdateConsent = async ({
		slackChannelId,
		consentState,
		reason,
	}: {
		slackChannelId: string;
		consentState: SlackConsentTarget;
		reason?: string;
	}) => {
		await updateSlackChannelConsent.mutateAsync({
			path: { workspaceSlug, slackChannelId },
			body: { consentState, reason },
		});
	};

	const handleRemoveChannel = async ({
		slackChannelId,
		reason,
	}: {
		slackChannelId: string;
		reason?: string;
	}) => {
		const trimmedReason = reason?.trim();
		await updateSlackChannelConsent.mutateAsync({
			path: { workspaceSlug, slackChannelId },
			body: {
				consentState: "REVOKED",
				reason: hasText(trimmedReason) ? trimmedReason : undefined,
			},
		});
	};

	const disconnectSlack = ({ connectionId: id, etag }: DisconnectTarget) => {
		disconnect.mutate({ path: { workspaceSlug, id }, headers: { "If-Match": etag } });
	};

	function removedErasure(): Extract<
		WorkspaceSlackConnectionSettingsProps,
		{ state: "disconnected" }
	>["erasure"] {
		if (entry?.eraseAfter === undefined) {
			return undefined;
		}
		return {
			eraseAfter: entry.eraseAfter,
			target: disconnectTargetOf(entry),
			effects: entry.disconnectEffects,
			onEraseNow: ({ connectionId: id, etag }) => {
				eraseRemoved.mutate({ path: { workspaceSlug, id }, headers: { "If-Match": etag } });
			},
			pending: eraseRemoved.isPending,
		};
	}

	function connectionSettings(): WorkspaceSlackConnectionSettingsProps {
		if (isConnectionActive) {
			return {
				state: "connected",
				reference: entry.reference,
				problem: entry.problem,
				scopeCheck: panelState(slackScopesQuery, ({ missingScopes }) => ({
					status: "ready" as const,
					missingScopes,
				})),
				onReconnect: startSlackOAuth,
				reconnectPending: connect.isPending,
				disconnectTarget: disconnectTargetOf(entry),
				disconnectEffects: entry.disconnectEffects,
				onDisconnect: disconnectSlack,
				disconnectPending: disconnect.isPending,
			};
		}
		if (entry?.noActionReason === "ERASING") {
			return { state: "erasing" };
		}
		if (entry?.noActionReason === "NOT_ENABLED") {
			return { state: "not-enabled", eraseAfter: entry.eraseAfter };
		}
		// An exception to the server's next action: it names none that gives an active connection with no
		// stored token a new one. Only connecting again does.
		if (entry?.nextAction === "CONNECT" || entry?.connectionState === "ACTIVE") {
			return {
				state: "disconnected",
				onConnect: startSlackOAuth,
				pending: connect.isPending,
				erasure: removedErasure(),
			};
		}
		return { state: "no-action" };
	}

	return {
		entry,
		selectionMissing: catalogQuery.isSuccess && entry === undefined,
		cleanupConnectionId: entry?.connectionId,
		connectionId,
		hasConnection,
		// Only a read that this page made counts: an earlier one can predate the connect.
		connectionStored:
			catalogQuery.isSuccess && catalogQuery.isFetchedAfterMount
				? entry?.connectionState === "ACTIVE"
				: undefined,
		problem: entry?.problem,
		isLoading,
		loadError,
		connectionRetained,
		loadFailure,
		syncStatusHeaderProps: sync.syncStatusHeaderProps,
		syncResourcesProps: sync.syncResourcesProps,
		jobHistoryProps: sync.jobHistoryProps,
		connectionSettingsProps: connectionSettings(),
		optOutsProps: isConnectionActive
			? ({ optOuts: optOuts.data ?? [], state: optOuts.state } satisfies SlackOptOutsCardProps)
			: undefined,
		channelsSettingsProps: {
			hasSlackConnection: isConnectionActive,
			channels: isConnectionActive ? (channels.data ?? []) : [],
			state: isConnectionActive ? channels.state : { status: "ready" },
			channelCandidates:
				!isConnectionActive || candidatesQuery.isError ? [] : (candidatesQuery.data ?? []),
			candidatesLoading: candidatesQuery.isLoading,
			candidatesFailure: candidatesQuery.isError
				? {
						error: candidatesQuery.error,

						...readRetry(candidatesQuery),
					}
				: undefined,
			onRegisterChannel: handleRegisterChannel,
			onUpdateConsent: handleUpdateConsent,
			onRemoveChannel: handleRemoveChannel,
			...history,
		} satisfies WorkspaceSlackChannelsSettingsProps,
	};
}
