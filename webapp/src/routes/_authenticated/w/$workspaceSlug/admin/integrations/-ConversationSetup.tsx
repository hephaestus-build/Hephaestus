import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useId, type ComponentProps } from "react";
import {
	getConnectionConversationsOptions,
	updateConnectionConversationsMutation,
} from "@/api/@tanstack/react-query.gen";
import type { ConnectionSwitch } from "@/api/types.gen";
import { ConnectionConversations } from "@/areas/context/connections/admin/integrations/ConnectionConversations";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { credentialConfirmation } from "@/routes/_authenticated/-credential-confirmation";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const LEVEL_ABOVE = {
	ORGANIZATION: "organization",
	WORKSPACE: "workspace",
	CONNECTION: undefined,
} as const;

function shownSwitch(value: ConnectionSwitch | undefined) {
	return (
		value && { enabled: value.enabled, offAbove: value.offAbove && LEVEL_ABOVE[value.offAbove] }
	);
}

export function ConversationSetup({
	workspaceSlug,
	connectionId,
	integration,
}: Pick<ComponentProps<typeof ConnectionConversations>, "integration"> & {
	workspaceSlug: string;
	connectionId: number;
}) {
	const id = useId();
	const client = useQueryClient();
	const path = { workspaceSlug, connectionId };
	const options = getConnectionConversationsOptions({ path });
	const conversations = useQuery({ ...options, refetchOnMount: "always" });
	useQueryReadRefusal(options.queryKey, conversations.isError, conversations.error);
	const change = useMutation({
		...updateConnectionConversationsMutation(),
		onSuccess: (saved) => {
			client.setQueryData(options.queryKey, saved);
		},
		onError: (error) => {
			if (!stepUpChallengeOf(error)) {
				toast.error("We could not save the conversation settings", {
					description: problemDetailOf(error),
				});
			}
		},
		// A lost response can follow a saved change, so the stored value is read again.
		onSettled: async () => client.invalidateQueries({ queryKey: options.queryKey }),
	});
	const changed = change.variables?.body.privateConversations === undefined ? "shared" : "private";
	return (
		<div id={id} tabIndex={-1}>
			{credentialConfirmation(change, id) ?? (
				<ConnectionConversations
					integration={integration}
					conversations={panelState(conversations, (saved) =>
						conversations.isFetchedAfterMount
							? {
									status: "ready" as const,
									shared: shownSwitch(saved.sharedConversations),
									private: shownSwitch(saved.privateConversations),
								}
							: { status: "loading" as const },
					)}
					saving={change.isPending ? changed : undefined}
					onChange={(audience, enabled) =>
						change.mutate({
							path,
							body:
								audience === "shared"
									? { sharedConversations: enabled }
									: { privateConversations: enabled },
						})
					}
				/>
			)}
		</div>
	);
}
