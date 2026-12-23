import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { combineReadFailures, panelState, readRetry } from "@/components/common/panel-state";
import { toast } from "@/lib/toast";

import {
	createConnectionMutation,
	disconnectConnectionMutation,
	getIntegrationCatalogOptions,
	getSlackScopesOptions,
	listSlackChannelCandidatesOptions,
	listSlackChannelConsentEventsQueryKey,
	listSlackChannelsOptions,
	registerSlackChannelMutation,
	updateSlackChannelConsentMutation,
} from "@/api/@tanstack/react-query.gen";

import { syncPollInterval } from "@/areas/connections/admin/integrations/sync-format";
import type {
	WorkspaceSlackChannelsSettingsProps,
	SlackConsentTarget,
} from "@/areas/connections/admin/integrations/WorkspaceSlackChannelsSettings";
import type { WorkspaceSlackConnectionSettingsProps } from "@/areas/connections/admin/integrations/WorkspaceSlackConnectionSettings";
import { useConnectionSync } from "@/areas/connections/hooks/use-connection-sync";
import { useSlackConsentHistory } from "@/areas/connections/hooks/use-slack-consent-history";
import { useLivePushUnavailable } from "@/areas/connections/hooks/use-sync-liveness";
import {
	type DisconnectTarget,
	disconnectTargetOf,
} from "@/areas/connections/lib/disconnect-target";
import { erasingPollInterval } from "@/areas/connections/lib/erasing-poll";
import { liveConnectionId } from "@/areas/connections/lib/live-connection";
import { queryErrorIsRetryable } from "@/components/common/QueryErrorAlert";
import { problemDetailOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** @param confirmsConnect the page opened with the answer to a connect, so it reads the connection again. */
export function useSlackIntegration(
	workspaceSlug: string,
	{ confirmsConnect = false }: { confirmsConnect?: boolean } = {},
) {
	const queryClient = useQueryClient();
	const livePushUnavailable = useLivePushUnavailable();

	const catalogQueryOptions = getIntegrationCatalogOptions({ path: { workspaceSlug } });
	const catalogQuery = useQuery({
		...catalogQueryOptions,
		refetchInterval: erasingPollInterval,
		// The menu reads this list too, and an answer that is still fresh would otherwise stop the read below.
		refetchOnMount: confirmsConnect ? "always" : true,
	});
	useQueryReadRefusal(catalogQueryOptions.queryKey, catalogQuery.isError, catalogQuery.error);
	// A failed refresh that can be retried keeps the connection this key last read, and what is open on
	// it, beside the failure. A refusal withdraws it at once, before its entry is evicted, so nothing
	// the connection owns stays actionable.
	const connectionRetained =
		catalogQuery.isRefetchError && queryErrorIsRetryable(catalogQuery.error);
	const catalog = !catalogQuery.isError || connectionRetained ? catalogQuery.data : undefined;
	const entry = catalog?.find((e) => e.kind === "SLACK");
	const connectionId = liveConnectionId(entry);
	const hasConnection = connectionId !== undefined;
	// The server refuses each action on Slack while the instance has it turned off.
	const isConnectionActive =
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
		isConnectionLoading: isLoading,
		connectionError: loadError,
		connectionReads: [catalogQuery],
		resourceNoun: "channel",
		resourceNounPlural: "channels",
		// Slack sends no message counts: in a quiet channel, a falling count would tell who opted out.
		expectedClassKeys: [],
	});

	// Slack answers this from the token itself. A failed read claims nothing, also over an earlier answer.
	const slackScopesQuery = useQuery({
		...getSlackScopesOptions({ path: { workspaceSlug } }),
		enabled: isConnectionActive,
	});

	const slackChannelsQueryOptions = listSlackChannelsOptions({ path: { workspaceSlug } });
	const slackChannelsQuery = useQuery({
		...slackChannelsQueryOptions,
		enabled: isConnectionActive,
		refetchInterval: (query) => {
			const hasActivating = (query.state.data ?? []).some((c) => c.consentState === "ACTIVATING");
			return hasActivating ? 5000 : syncPollInterval(sync.hasActiveJob, livePushUnavailable);
		},
	});
	useQueryReadRefusal(
		slackChannelsQueryOptions.queryKey,
		slackChannelsQuery.isError,
		slackChannelsQuery.error,
	);
	// A retryable failed refresh keeps the channels this key last read, with the failure beside them.
	// A refusal, or a read that never succeeded, shows none.
	const channelsRetained =
		slackChannelsQuery.isRefetchError && queryErrorIsRetryable(slackChannelsQuery.error);
	const channelsFailed = slackChannelsQuery.isError && !channelsRetained;

	// The channels Slack lists for the picker are a separate read: its failure stays in the picker,
	// and the monitored channels and the pasted-reference path do not depend on it.
	const slackChannelCandidatesQueryOptions = listSlackChannelCandidatesOptions({
		path: { workspaceSlug },
	});
	const history = useSlackConsentHistory(workspaceSlug);

	const candidatesQuery = useQuery({
		...slackChannelCandidatesQueryOptions,
		enabled: isConnectionActive,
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
		channelsSettingsProps: {
			hasSlackConnection: isConnectionActive,
			channels: isConnectionActive && !channelsFailed ? (slackChannelsQuery.data ?? []) : [],
			loading: isConnectionActive && slackChannelsQuery.isLoading,
			isError: isConnectionActive && channelsFailed,
			error: slackChannelsQuery.error,
			...readRetry(slackChannelsQuery),
			refreshFailure:
				isConnectionActive && channelsRetained
					? {
							error: slackChannelsQuery.error,

							...readRetry(slackChannelsQuery),
						}
					: undefined,
			channelCandidates: candidatesQuery.isError ? [] : (candidatesQuery.data ?? []),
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
