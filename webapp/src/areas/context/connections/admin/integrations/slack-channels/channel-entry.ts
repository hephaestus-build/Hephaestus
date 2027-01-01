import type { ConnectionChannel, SlackReadersNoticeState } from "@/api/types.gen";
import type { ConnectionEntry } from "@/areas/context/connections/admin/integrations/WorkspaceConnectionEntries";

/** Who can read the threads of a channel in Hephaestus, by the state of its notice. */
const READERS = {
	not_posted: "Thread participants only",
	posting: "Posting notice…",
	posted: "Thread access notice posted",
	failed: "Couldn’t post notice",
} satisfies Record<SlackReadersNoticeState, string>;

function noteOf({ consent, pauseReason, readersNotice }: ConnectionChannel) {
	if (consent === "pending") {
		return { text: "Not started" };
	}
	if (consent === "activating") {
		return { text: "Activating" };
	}
	if (consent === "failed") {
		return { text: "Activation failed", destructive: true };
	}
	if (consent === "active") {
		return { text: READERS[readersNotice], destructive: readersNotice === "failed" };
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
