import { renderHook, waitFor } from "@testing-library/react";
import { expect, it, vi } from "vitest";
import { adapters, byProvider, useArtwork, workType, workTypeOfKey } from "./registry";

const loaded = vi.hoisted(() => new Set<string>());
vi.mock(import("./github/artwork"), async (load) => {
	loaded.add("GITHUB");
	return load();
});
vi.mock(import("./gitlab/artwork"), async (load) => {
	loaded.add("GITLAB");
	return load();
});

it("loads artwork for each displayed tool and leaves unknown history neutral", async () => {
	const view = renderHook(({ provider }) => useArtwork(provider), {
		initialProps: { provider: "REMOVED_TOOL" },
	});
	expect(view.result.current).toBeUndefined();
	expect(loaded.size).toBe(0);
	view.rerender({ provider: "GITHUB" });
	await waitFor(() => expect(view.result.current?.kind?.("scm.pull_request")).toBeDefined());
	expect([...loaded]).toStrictEqual(["GITHUB"]);
	const other = renderHook(() => useArtwork("GITLAB"));
	await waitFor(() => expect(other.result.current?.kind?.("scm.pull_request")).toBeDefined());
	expect(other.result.current?.kind?.("scm.pull_request")).not.toBe(
		view.result.current?.kind?.("scm.pull_request"),
	);
	expect([...loaded]).toStrictEqual(["GITHUB", "GITLAB"]);
	view.rerender({ provider: "REMOVED_TOOL" });
	expect(view.result.current).toBeUndefined();
	view.unmount();
	other.unmount();
});

it("names review requests and failed checks in each tool", () => {
	expect(byProvider.get("GITHUB")?.reviewSections?.requests).toBe("Review requested");
	expect(byProvider.get("GITLAB")?.reviewSections?.requests).toBe("Review requested");
	expect(byProvider.get("GITHUB")?.reviewSections?.failed).toBe("Checks failing");
	expect(byProvider.get("GITLAB")?.reviewSections?.failed).toBe("Failed pipelines");
	expect(byProvider.get("SLACK")?.reviewSections).toBeUndefined();
});

it("keeps a native type and its states separate from the shared API kind", () => {
	const merge = workType("GITLAB", "scm.pull_request");
	expect(merge?.key).toBe("gitlab.merge_request");
	expect(workType("GITLAB", "gitlab.merge_request")).toBe(merge);
	expect(merge?.states).toContain("MERGED");
	expect(workType("GITHUB", "gitlab.merge_request")).toBeUndefined();
	expect(workType("GITHUB", "scm.pull_request")?.key).toBe("github.pull_request");
	expect(workType("GITHUB", "scm.issue")?.states).not.toContain("MERGED");
	expect(workType("SLACK", "slack.thread")?.states).toStrictEqual([]);
	expect(workType("OUTLINE", "outline.document")?.states).toContain("ARCHIVED");
	expect(workType("FIGMA", "figma.board")?.states).toStrictEqual([]);
});

it("resolves native keys from Work addresses without guessing a provider from an API kind", () => {
	expect(workTypeOfKey("gitlab.merge_request")).toMatchObject({
		provider: "GITLAB",
		tool: "GitLab",
		kind: "scm.pull_request",
		label: "Merge requests",
	});
	for (const { provider, activityMeasures = [] } of adapters) {
		for (const type of activityMeasures) {
			expect(workTypeOfKey(type.key)).toMatchObject({ provider, key: type.key, kind: type.kind });
		}
	}
	for (const key of ["scm.pull_request", "github", "", "unknown.item"]) {
		expect(workTypeOfKey(key)).toBeUndefined();
	}
});
