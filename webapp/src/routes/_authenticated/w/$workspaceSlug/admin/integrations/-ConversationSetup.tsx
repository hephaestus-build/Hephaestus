import { useId, type ComponentProps } from "react";
import type { ConnectionSwitch } from "@/api/types.gen";
import { ConnectionConversations } from "@/areas/context/connections/admin/integrations/ConnectionConversations";
import { useConnectionConversations } from "@/areas/mentoring/conversations/admin/use-connection-conversations";
import { panelState } from "@/lib/panel-state";
import { credentialConfirmation } from "@/modules/accounts/signin/credential-confirmation";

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
	const { conversations, change } = useConnectionConversations(workspaceSlug, connectionId);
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
							path: { workspaceSlug, connectionId },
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
