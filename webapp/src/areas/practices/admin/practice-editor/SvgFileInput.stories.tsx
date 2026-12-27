import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { chooseFile } from "@/stories/file-picker";

import { deferred, nextFrame } from "@/test/async";
import { MAX_SVG_BYTES, NO_VISUAL } from "./practice-guidance-draft";
import { SvgFileInput } from "./SvgFileInput";

const meta = preview.meta({
	component: SvgFileInput,
	tags: ["autodocs"],
	args: { draft: NO_VISUAL, children: "Choose SVG", onRead: fn(), onError: fn() },
});

/** A file that passes the picker filter still needs a size and content check. */
export const UploadError = meta.story({
	play: async ({ args, canvasElement }) => {
		chooseFile(canvasElement, new File(["x".repeat(MAX_SVG_BYTES + 1)], "large.svg"));
		await waitFor(async () =>
			expect(args.onError).toHaveBeenCalledWith(expect.stringContaining("larger than")),
		);
		await expect(args.onRead).not.toHaveBeenCalled();
	},
});

/** The last choice wins even if the first file finishes reading later. */
export const ReplaceWhileReading = meta.story({
	play: async ({ args, canvasElement }) => {
		const old = deferred<string>();
		const first = new File(["old"], "old.svg", { type: "image/svg+xml" });
		const read = fn(async () => old.promise);
		first.text = read;
		chooseFile(canvasElement, first);
		await waitFor(async () => expect(read).toHaveBeenCalledOnce());
		const svg = '<svg viewBox="0 0 16 16"></svg>';
		chooseFile(canvasElement, new File([svg], "new.svg", { type: "image/svg+xml" }));
		await waitFor(async () => expect(args.onRead).toHaveBeenCalledWith(svg, "new.svg"));
		old.resolve("<svg></svg>");
		await nextFrame();
		await expect(args.onRead).toHaveBeenCalledOnce();
	},
});
