import { renderHook, waitFor } from "@testing-library/react";
import { expect, it } from "vitest";
import { loadArtwork } from "./artwork";
import { useScopeGlyph } from "./registry";
import { workSourceSettings } from "./setup";

it.each([
	["GITHUB", "github.repository", "repositories"],
	["GITLAB", "gitlab.project", "projects"],
	["SLACK", "chat.channel", "channels"],
	["OUTLINE", "docs.collection", "collections"],
	["FIGMA", "design.board", "boards"],
])("uses the %s scope for settings and empty sync results", async (provider, kind, plural) => {
	const source = workSourceSettings(provider);
	expect(source.scope?.many).toBe(plural);
	const artwork = await loadArtwork(provider);
	const expected = artwork?.kind?.(kind);
	expect(expected).toBeDefined();
	const view = renderHook(() => useScopeGlyph(provider));
	await waitFor(() => expect(view.result.current).toBe(expected));
	view.unmount();
});

it("keeps supplied scope names without inventing a tool for an unknown source", () => {
	const scope = { one: "notebook", many: "notebooks" };
	expect(workSourceSettings("UNKNOWN", scope)).toStrictEqual({ scope });
});

it("uses the connection's own scope in the selection prompt", () => {
	const scope = { one: "archive", many: "archives" };
	expect(workSourceSettings("GITLAB", scope).select?.("Example")).toContain(
		"Add an archive to Example",
	);
});
