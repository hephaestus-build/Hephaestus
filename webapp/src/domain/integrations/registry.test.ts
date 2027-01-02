import { renderHook, waitFor } from "@testing-library/react";
import { expect, it, vi } from "vitest";
import { projectHost, reviewKeywords } from "@/domain/integrations/tool-navigation";
import { itemKindNoun } from "@/domain/items/item-kinds";
import { useArtwork, workGlyph } from "./artwork";
import { adapters, workType, workTypeOfKind } from "./registry";

const loaded = vi.hoisted(() => new Set<string>());
vi.mock(import("@/integrations/github/artwork"), async (load) => {
	loaded.add("GITHUB");
	return load();
});
vi.mock(import("@/integrations/gitlab/artwork"), async (load) => {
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
	await waitFor(() => expect(view.result.current?.kind?.("github.pull_request")).toBeDefined());
	expect([...loaded]).toStrictEqual(["GITHUB"]);
	const other = renderHook(() => useArtwork("GITLAB"));
	await waitFor(() => expect(other.result.current?.kind?.("gitlab.merge_request")).toBeDefined());
	expect(other.result.current?.kind?.("gitlab.merge_request")).not.toBe(
		view.result.current?.kind?.("github.pull_request"),
	);
	expect([...loaded]).toStrictEqual(["GITHUB", "GITLAB"]);
	view.rerender({ provider: "REMOVED_TOOL" });
	expect(view.result.current).toBeUndefined();
	view.unmount();
	other.unmount();
});

it("names connected design files before the provider artwork loads", () => {
	expect(itemKindNoun("figma.file", 2)).toBe("design files");
	expect(workGlyph("figma.file")).not.toBe(workGlyph("unknown.item"));
	expect(workGlyph("figma.file")).not.toBe(workGlyph("figma.board"));
});

it("finds the tool that hosts the repository of this project", () => {
	expect(projectHost.provider).toBe("GITHUB");
});

it("finds review settings by the terms of both code hosts", () => {
	expect(reviewKeywords).toStrictEqual(expect.arrayContaining(["pull requests", "merge requests"]));
});

it("keeps native work types and their states specific to the provider", () => {
	const merge = workType("GITLAB", "gitlab.merge_request");
	expect(merge?.label).toBe("Merge requests");
	expect(workType("GITLAB", "github.pull_request")).toBeUndefined();
	expect(merge?.states).toContain("MERGED");
	expect(workType("GITHUB", "gitlab.merge_request")).toBeUndefined();
	expect(workType("GITHUB", "github.pull_request")?.label).toBe("Pull requests");
	expect(workType("GITHUB", "github.issue")?.states).not.toContain("MERGED");
	expect(workType("SLACK", "slack.thread")?.states).toStrictEqual([]);
	expect(workType("OUTLINE", "outline.document")?.states).toContain("ARCHIVED");
	expect(workType("FIGMA", "figma.board")?.states).toStrictEqual([]);
	expect(workType("FIGMA", "figma.file")?.states).toStrictEqual([]);
});

it("finds the tool of each kind in a work address and none for an unknown one", () => {
	expect(workTypeOfKind("gitlab.merge_request")).toMatchObject({
		provider: "GITLAB",
		tool: "GitLab",
		kind: "gitlab.merge_request",
		label: "Merge requests",
	});
	for (const { provider, activityMeasures = [] } of adapters) {
		for (const type of activityMeasures) {
			expect(workTypeOfKind(type.kind)).toMatchObject({ provider, kind: type.kind });
		}
	}
	for (const kind of ["pull_request", "github", "", "unknown.item"]) {
		expect(workTypeOfKind(kind)).toBeUndefined();
	}
});
