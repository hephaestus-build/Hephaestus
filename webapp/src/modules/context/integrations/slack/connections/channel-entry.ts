import type { ConnectionChannel } from "@/api/types.gen";
import type { ConnectionEntry } from "@/modules/context/connections/WorkspaceConnectionEntries";

function noteOf({ consent, pauseReason }: ConnectionChannel) {
	if (consent === "pending") {
		return { text: "Not started" };
	}
	if (consent === "activating") {
		return { text: "Activating" };
	}
	if (consent === "failed") {
		return { text: "Activation failed", destructive: true };
	}
	return pauseReason === "app_removed"
		? { text: "Hephaestus was removed from this channel." }
		: undefined;
}

/** One channel as a row of what the connection reads. */
export function channelEntry(channel: ConnectionChannel): ConnectionEntry {
	const { nativeId, name, state, reason, archived, pauseReason, updatedAt, can } = channel;
	let shown: string = state;
	if (archived) {
		shown = "archived";
	} else if (pauseReason === "not_found") {
		shown = "not_found";
	}
	return {
		nativeId,
		name: `#${name}`,
		state: shown,
		reason,
		note: noteOf(channel),
		updatedAt,
		can,
	};
}
