import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

import {
	endConnectionChannelMutation,
	getConnectionChannelOptions,
	includeConnectionChannelsMutation,
	listAvailableConnectionChannelsOptions,
	listConnectionChannelConsentEventsOptions,
	listConnectionChannelsOptions,
	listConnectionChannelsQueryKey,
	updateConnectionChannelMutation,
} from "@/api/@tanstack/react-query.gen";
import type {
	ConnectionChannel,
	ConnectionChannelConsentTarget,
	ListConnectionChannelsData,
} from "@/api/types.gen";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { removalState } from "@/modules/context/connections/removed-work";
import { useWorkspaceTools } from "@/modules/context/connections/workspace-tools";
import { useSlackReadersNotice } from "@/modules/context/integrations/slack/connections/use-slack-readers-notice";
import { syncPollInterval } from "@/modules/context/sync/sync-poll";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const connectionChannelsKey = (path: ListConnectionChannelsData["path"]) =>
	listConnectionChannelsQueryKey({ path });

interface Target {
	workspaceSlug: string;
	connectionId: number | undefined;
	/** The server refuses each step while the connection is not active. */
	active: boolean;
	/** A sync that runs changes the states, so the list reads quickly until it ends. */
	syncing: boolean;
	/** A step changes what the sync status and the history show. */
	onChanged: () => void;
}

/** A channel changes by itself while it imports, activates or gets a notice. */
function isMoving({ state, consent, readersNotice }: ConnectionChannel) {
	return state === "importing" || consent === "activating" || readersNotice === "posting";
}

/**
 * The channels that a Slack connection includes, the steps the server allows on each, and the
 * channels it can include. A dialog reads what it shows when it opens.
 */
export function useConnectionChannels({
	workspaceSlug,
	connectionId,
	active,
	syncing,
	onChanged,
}: Target) {
	const queryClient = useQueryClient();
	const path = { workspaceSlug, connectionId: connectionId ?? -1 };
	const enabled = active && connectionId !== undefined;

	const listOptions = listConnectionChannelsOptions({ path });
	const list = useQuery({
		...listOptions,
		enabled,
		refetchInterval: ({ state }) =>
			syncPollInterval(syncing || (state.data?.channels.some(isMoving) ?? false)),
	});
	useQueryReadRefusal(listOptions.queryKey, list.isError, list.error);
	const channels = retainedRead(list);
	const listed = channels.data?.channels ?? [];
	const listedChannel = (nativeId: string | undefined) =>
		enabled ? listed.find((channel) => channel.nativeId === nativeId) : undefined;
	const refresh = () => {
		void queryClient.invalidateQueries({ queryKey: listOptions.queryKey });
		onChanged();
	};

	const [pendingId, setPendingId] = useState<string>();
	const update = useMutation({
		...updateConnectionChannelMutation(),
		onSuccess: ({ consent }, { body }) => {
			if (consent === "activating") {
				toast.success("Activation requested");
			} else {
				toast.success(body.consent === "paused" ? "Channel paused" : "Channel resumed");
			}
		},
		onError: (error) => {
			toast.error("Couldn’t update the channel", { description: problemDetailOf(error) });
		},
		onSettled: (_, __, { path: changed }) => {
			setPendingId(undefined);
			void queryClient.invalidateQueries({
				queryKey: listConnectionChannelConsentEventsOptions({ path: changed }).queryKey,
			});
			refresh();
		},
	});
	const setConsent = async (nativeId: string, consent: ConnectionChannelConsentTarget) => {
		setPendingId(nativeId);
		await update.mutateAsync({ path: { ...path, nativeId }, body: { consent } });
	};

	// Each dialog belongs to a channel on the list. When the channel leaves the list, also because
	// the read is refused or the connection stops, the dialog closes and does not open again by itself.
	const [activatingId, setActivatingId] = useState<string>();
	if (activatingId !== undefined && listedChannel(activatingId) === undefined) {
		setActivatingId(undefined);
	}
	const [historyId, setHistoryId] = useState<string>();
	if (historyId !== undefined && listedChannel(historyId) === undefined) {
		setHistoryId(undefined);
	}
	const [endingId, setEndingId] = useState<string>();
	if (endingId !== undefined && listedChannel(endingId) === undefined) {
		setEndingId(undefined);
	}

	const events = useQuery({
		...listConnectionChannelConsentEventsOptions({
			path: { ...path, nativeId: historyId ?? "" },
		}),
		enabled: historyId !== undefined,
	});

	const detailOptions = getConnectionChannelOptions({
		path: { ...path, nativeId: endingId ?? "" },
	});
	const detail = useQuery({
		...detailOptions,
		enabled: endingId !== undefined,
		// The version must be the current one.
		staleTime: 0,
		gcTime: 0,
	});
	const end = useMutation({
		...endConnectionChannelMutation(),
		onSuccess: (_, { path: removed }) => {
			toast.success("Channel removed");
			// A dialog that opened for another channel in the meantime stays.
			setEndingId((current) => (current === removed.nativeId ? undefined : current));
		},
		onError: (error) => {
			// The channel changed after the dialog read it. The dialog stays and reads it again.
			if (problemStatusOf(error) === 409) {
				toast.error("This channel changed. Review the updated list before removing it.");
				void queryClient.invalidateQueries({ queryKey: detailOptions.queryKey });
				return;
			}
			toast.error("Couldn’t remove the channel", { description: problemDetailOf(error) });
		},
		onSettled: () => {
			setPendingId(undefined);
			refresh();
		},
	});
	const version = detail.data?.channel.version;
	const workspaceTools = useWorkspaceTools();

	const [addOpen, setAddOpen] = useState(false);
	if (addOpen && !enabled) {
		setAddOpen(false);
	}
	const available = useQuery({
		...listAvailableConnectionChannelsOptions({ path }),
		enabled: addOpen && enabled,
		// Each open reads again, so a channel that the app was invited to a moment ago appears.
		staleTime: 0,
		retry: false,
	});
	const include = useMutation({
		...includeConnectionChannelsMutation(),
		onSettled: refresh,
	});

	const readersNotice = useSlackReadersNotice(path, refresh);

	return {
		enabled,
		channels: enabled ? listed : [],
		state: channels.state,
		pendingId,
		onPause: ({ nativeId }: { nativeId: string }) => {
			// The toast of the mutation reports a failure.
			setConsent(nativeId, "paused").catch(() => undefined);
		},
		onResume: ({ nativeId }: { nativeId: string }) => {
			setConsent(nativeId, "active").catch(() => undefined);
		},
		activating: listedChannel(activatingId),
		onActivatingChange: (channel: { nativeId: string } | undefined) => {
			setActivatingId(channel?.nativeId);
		},
		/** Rejects to keep the dialog open. */
		onActivate: async ({ nativeId }: { nativeId: string }) => setConsent(nativeId, "active"),
		historyChannel: listedChannel(historyId),
		history: panelState(events, (items) => ({
			status: "ready" as const,
			// Newest first; the server answers oldest first.
			events: [...items].reverse(),
		})),
		onHistoryChange: (channel: { nativeId: string } | undefined) => {
			setHistoryId(channel?.nativeId);
		},
		endingId,
		ending: removalState(detail, workspaceTools),
		onEndingChange: (channel: { nativeId: string } | undefined) => {
			setEndingId(channel?.nativeId);
		},
		onEnd: ({ nativeId }: { nativeId: string }) => {
			if (version === undefined) {
				return;
			}
			setPendingId(nativeId);
			end.mutate({ path: { ...path, nativeId }, query: { version } });
		},
		addOpen,
		onAddOpenChange: setAddOpen,
		available: panelState(available, ({ channels: items }) => ({
			status: "ready" as const,
			items,
		})),
		privateIds: new Set(
			available.data?.channels
				.filter((channel) => channel.privateChannel)
				.map((channel) => channel.nativeId),
		),
		/** Resolves with what the server included and what it refused, each with its reason. */
		onInclude: async (nativeIds: readonly string[]) => {
			const { results } = await include.mutateAsync({
				path,
				body: { channels: nativeIds.map((nativeId) => ({ nativeId })) },
			});
			return results;
		},
		readersNotice,
	};
}
