import mark from "@docs-brand/figma-plugin-icon-128.png?inline";
import { expect, fn } from "storybook/test";
import type { FigmaPart } from "@/api/types.gen";

import preview from "#.storybook/preview";
import { FileContent } from "./FileContent";

function node(partKey: string, type: string, content: string, rest: Partial<FigmaPart> = {}) {
	const { fields, ...part } = rest;
	return {
		partType: "node",
		partKey,
		format: "TEXT",
		content,
		fields: { type, ...fields },
		...part,
	} satisfies FigmaPart;
}
const frame = node("6:7", "FRAME", "Checkout");
const text = node("6:8", "TEXT", "Save card", { parent: "6:7" });
const meta = preview.meta({
	component: FileContent,
	args: {
		state: { status: "ready", parts: [frame, text] },
		partLink: (id) => <a href={`#${id}`} />,
	},
});
export const Pages = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link")).toHaveAttribute("href", "#6:7");
		await expect(canvas.getByText(/TEXT Save card/u)).toBeVisible();
	},
});
export const RenderedFrame = meta.story({
	args: {
		state: {
			status: "ready",
			parts: [node("2:8", "FRAME", "Workspace mark")],
			image: {
				mimeType: "image/png",
				data: mark.slice(mark.indexOf(",") + 1),
				sha256: "1f42f0f676a51d3d15632bdc24f75f1892f3444a32e148c063a767903f5b33f3",
			},
		},
	},
	play: async ({ canvas }) => {
		const picture = canvas.getByRole("img", { name: "Workspace mark" });
		await expect(picture).toBeVisible();
		await expect(picture).toHaveAttribute("src", mark);
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Failed = meta.story({
	args: {
		state: { status: "error", error: new Error("Unavailable"), onRetry: fn(), pending: false },
	},
});
export const NoComments = meta.story({ args: { state: { status: "ready", parts: [] } } });
export const MissingFrame = meta.story({
	args: { state: { status: "ready", parts: [], gap: "UNAVAILABLE" } },
});
export const LargeFile = meta.story({
	args: { state: { status: "ready", parts: [], gap: "TOO_LARGE" } },
});
export const PictureUnavailable = meta.story({
	args: { state: { status: "ready", parts: [frame, text], gap: "UNAVAILABLE" } },
});
export const FigJam = meta.story({
	args: {
		state: {
			status: "ready",
			parts: [
				node("1:2", "SECTION", "What makes checkout easier?"),
				node("1:3", "STICKY", "Let me save this card", { parent: "1:2" }),
				node("1:4", "CONNECTOR", "", { parent: "1:2", fields: { from: "1:3", to: "1:5" } }),
				node("1:5", "STICKY", "Show saved cards first", { parent: "1:2" }),
			],
		},
	},
});

export const Comments = meta.story({
	args: {
		state: {
			status: "ready",
			parts: [
				{
					partType: "comment",
					partKey: "31",
					format: "TEXT",
					content: "Mira · 2027-01-01T10:00:00Z Can people save a card here?",
					fields: {},
				},
				{
					partType: "comment",
					partKey: "32",
					format: "TEXT",
					content: "Sam · 2027-01-01T11:00:00Z Yes, after the first payment.",
					fields: {},
					parent: "31",
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

export const Versions = meta.story({
	args: {
		state: {
			status: "ready",
			parts: [],
			versions: [
				{ id: "41", time: new Date("2027-01-01T10:00:00Z"), savedBy: "Mira", name: "Checkout" },
				{ id: "40", time: new Date("2026-12-31T10:00:00Z") },
			],
			gap: "INCOMPLETE",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^Checkout · Mira · /u)).toBeVisible();
		await expect(canvas.getByText("Some details are unavailable")).toBeVisible();
		await expect(canvas.getAllByRole("listitem")).toHaveLength(2);
	},
});
