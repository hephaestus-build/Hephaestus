import type { IntegrationCatalogEntry } from "@/api/types.gen";

const ERASING_POLL_MS = 60_000;

/** The server tries an unfinished erasure again by itself and pushes no event for it, so a page that shows it asks. */
export function erasingPollInterval({ state }: { state: { data?: IntegrationCatalogEntry[] } }) {
	return state.data?.some((entry) => entry.noActionReason === "ERASING") === true
		? ERASING_POLL_MS
		: false;
}
