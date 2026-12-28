import { describe, expect, it } from "vitest";

import { workspaceReturnTo } from "@/areas/workspaces/lib/workspace-return-to";

describe("workspaceReturnTo", () => {
	it("leads back to a page of the workspace, with its search and fragment", () => {
		expect(workspaceReturnTo("/w/acme/work?view=yours&range=all#latest", "acme", "example")).toBe(
			"/w/acme/work?view=yours&range=all#latest",
		);
	});

	it("leads back to Home and keeps its fragment", () => {
		expect(workspaceReturnTo("/home#goal", "acme", "onboarding")).toBe("/home#goal");
	});

	it.each([
		["an address outside Hephaestus", "https://evil.example/"],
		["another workspace", "/w/lab/work"],
		["a workspace whose name starts the same", "/w/acme-lab/work"],
		["a path that climbs out of the workspace", "/w/acme/%2e%2e/lab"],
		["a path that climbs out after a second decoding", "/w/acme/%252e%252e/lab"],
		["the page itself", "/w/acme/example?view=evidence"],
		["no address", undefined],
	])("leads to the workspace's home for %s", (_, value) => {
		expect(workspaceReturnTo(value, "acme", "example")).toBe("/w/acme");
	});
});
