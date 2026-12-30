import { renderHook, waitFor } from "@testing-library/react";
import { expect, it, vi } from "vitest";
import { useArtwork } from "./registry";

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
