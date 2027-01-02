import { renderHook, waitFor } from "@testing-library/react";
import { expect, it } from "vitest";
import { loadArtwork } from "./artwork";
import { useScopeGlyph } from "./registry";
import { otherCodeHostWork, setupForName, workSourceSettings } from "./setup";

it.each([
	["GITHUB", "github.repository", "repositories"],
	["GITLAB", "gitlab.project", "projects"],
	["SLACK", "chat.channel", "channels"],
	["OUTLINE", "docs.collection", "collections"],
	["FIGMA", "figma.file", "files"],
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

it("names the work that only one code host has with the name of its tool", () => {
	expect(otherCodeHostWork()).toBe("GitHub Discussions and Projects");
});

it.each([
	["GitHub", "pull request", "repositories"],
	["GitLab", "merge request", "projects"],
	["Figma", "design", "files"],
	["Outline", "document", "collections"],
	["Slack", undefined, "channels"],
])("uses the registered review and conversation words for %s", (name, change, entries) => {
	const setup = setupForName(name);
	expect(setup.reviewChange).toBe(change);
	expect(setup.sharedConversation).toContain(entries);
});

it("rejects an unknown connection name", () => {
	expect(() => setupForName("Unknown")).toThrow("Missing setup for Unknown");
});

it("restores the file or folder that was selected before sign-in", () => {
	const input = setupForName("Figma").scopeInput;
	expect(input?.parse(input.format("file:abc123"))).toBe("file:abc123");
	expect(input?.parse(input.format("folder:234"))).toBe("folder:234");
});
