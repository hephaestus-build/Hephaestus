import { setupByProvider } from "@/domain/integrations/setup";

const UNFINISHED = "The connection did not finish. Start it again.";

/**
 * Why a connection did not finish, by the reason code that the server adds to the address. The address
 * carries only the code, and each integration supplies its own messages.
 */
export const CONNECT_FAILURES = new Map([
	["missing_state", UNFINISHED],
	["strategy_error", UNFINISHED],
	["finalize_failed", UNFINISHED],
	["unknown_kind", "This integration is not available on this instance."],
	["access_denied", "You cancelled the connection. Start it again to connect."],
	["provider_error", "The provider refused the connection. Start it again."],
	[
		"browser_unconfirmed",
		"Hephaestus could not confirm that this browser started the connection. Start it again from Hephaestus in this browser.",
	],
	[
		"invalid_state",
		"This connection link expired or was already used. Start the connection again.",
	],
	[
		"kind_mismatch",
		"This connection link belongs to another integration. Start the connection again.",
	],
	[
		"maintenance",
		"Hephaestus was updating, so the connection did not finish. Start it again in a few minutes.",
	],
	["workspace_not_found", "The workspace was deleted or is being deleted."],
	["superseded", "The connection changed after you started. Start a new one."],
	[
		"public_address_not_confirmed",
		"The connection did not finish. An instance admin must confirm this server's address first. Then start it again.",
	],
	[
		"provider_resource_pending",
		"Hephaestus still has to remove an earlier connection at the provider. Ask an instance admin to review the removal.",
	],
	[
		"not_allowed",
		"You can no longer connect integrations in this workspace. Ask a workspace admin to connect it.",
	],
	["busy", "The workspace was busy, so nothing was connected. Start the connection again."],
	[
		"connected_elsewhere",
		"This is already connected to another workspace in Hephaestus. Disconnect it there first, or ask an instance admin.",
	],
	[
		"removed_data_kept",
		"This workspace still stores data from an earlier connection. Connect that one again, or erase its data on the page of the integration. If the erasure already runs, try again in a few minutes.",
	],
	[
		"transition_conflict",
		"The connection changed while you connected it. Reload the integration page and try again.",
	],
	...[...setupByProvider.values()].flatMap(({ connectionFailures }) => connectionFailures ?? []),
]);

export function connectFailureText(reason: string | undefined): string {
	return CONNECT_FAILURES.get(reason ?? "") ?? UNFINISHED;
}
