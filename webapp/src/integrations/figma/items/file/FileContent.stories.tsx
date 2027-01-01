import mark from "@docs-brand/figma-plugin-icon-128.png?inline";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { FileContent } from "./FileContent";

const frame = { kind: "FRAME", place: "6:7", content: "FRAME Checkout" } as const;
const text = { kind: "TEXT", place: "6:8", content: "  TEXT Save card" } as const;
const meta = preview.meta({
	component: FileContent,
	args: {
		state: { status: "ready", parts: [frame, text] },
		partLink: (id) => <a href={`#${id}`} />,
	},
});
export const Pages = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /Checkout/u })).toHaveAttribute("href", "#6:7");
	},
});
export const RenderedFrame = meta.story({
	args: {
		state: {
			status: "ready",
			parts: [{ kind: "FRAME", place: "2:8", content: "FRAME Workspace mark" }],
			image: {
				mimeType: "image/png",
				data: mark.slice(mark.indexOf(",") + 1),
				sha256: "1f42f0f676a51d3d15632bdc24f75f1892f3444a32e148c063a767903f5b33f3",
			},
		},
	},
	play: async ({ canvas }) => {
		const picture = canvas.getByRole("img", { name: "FRAME Workspace mark" });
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
				{ kind: "FRAME", place: "1:2", content: "SECTION What makes checkout easier?" },
				{ kind: "TEXT", place: "1:3", content: "  STICKY Let me save this card" },
				{ kind: "TEXT", place: "1:4", content: "  CONNECTOR 1:3 → 1:5" },
				{ kind: "TEXT", place: "1:5", content: "  STICKY Show saved cards first" },
			],
		},
	},
});
