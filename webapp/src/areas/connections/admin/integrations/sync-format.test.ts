import { describe, expect, it } from "vitest";

import {
	phaseLabel,
	freshnessTone,
	jobStatusLabel,
	jobTriggerLabel,
	jobTypeLabel,
	returnedJobMessage,
} from "./sync-format";

it("names the membership phase for the connection being synced", () => {
	expect(phaseLabel("teams", { kind: "GITLAB" })).toBe("Groups");
	expect(phaseLabel("teams", { kind: "GITHUB" })).toBe("Teams");
});

it("judges no age by a freshness that this build does not know", () => {
	expect(freshnessTone("VERY_STALE")).toBe("veryStale");
	// @ts-expect-error A value that a newer server could send.
	expect(freshnessTone("ANCIENT")).toBe("unknown");
});

describe("a sync job value that this build does not know", () => {
	it("is named by its own token in sentence case", () => {
		expect(jobStatusLabel("PAUSED_BY_PROVIDER")).toBe("Paused by provider");
		expect(jobTypeLabel("REPLAY")).toBe("Replay");
		expect(jobTriggerLabel("WEBHOOK")).toBe("Webhook");
		expect(jobStatusLabel("SUCCEEDED")).toBe("Succeeded");
	});

	it("still says what a returned job did", () => {
		expect(
			returnedJobMessage({
				type: "RECONCILIATION",
				status: "PAUSED_BY_PROVIDER",
				cancelRequested: false,
			}),
		).toBe("Sync paused by provider");
	});
});
