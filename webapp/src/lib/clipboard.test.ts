import { afterEach, assert, beforeEach, describe, expect, it, vi } from "vitest";
import { toast } from "@/lib/toast";

import { copyRichText } from "./clipboard";

/** Holds the formats it is given, as the browser's `ClipboardItem` does. */
class ClipboardItemStub {
	readonly items: Record<string, Blob>;

	constructor(items: Record<string, Blob>) {
		this.items = items;
	}
}

/** Each written item's formats, read as text the way a paste reads them. */
const pasted: Record<string, string>[] = [];

const content = {
	text: "## Activity\n\n- [Title](https://example.com)",
	html: "<h2>Activity</h2>",
};

describe("copyRichText", () => {
	const write = vi.fn<(items: ClipboardItemStub[]) => Promise<void>>();
	const writeText = vi.fn<(text: string) => Promise<void>>();

	beforeEach(() => {
		write.mockImplementation(async (items) => {
			for (const item of items) {
				const formats: Record<string, string> = {};
				for (const [type, blob] of Object.entries(item.items)) {
					formats[type] = await blob.text();
				}
				pasted.push(formats);
			}
		});
		writeText.mockResolvedValue();
		Object.defineProperty(navigator, "clipboard", {
			value: { write, writeText },
			configurable: true,
		});
	});

	afterEach(() => {
		vi.unstubAllGlobals();
		vi.restoreAllMocks();
		write.mockReset();
		writeText.mockReset();
		pasted.length = 0;
	});

	it("writes the text and the HTML as one item", async () => {
		vi.stubGlobal("ClipboardItem", ClipboardItemStub);
		const success = vi.spyOn(toast, "success");

		await expect(copyRichText(content, "Copied 1 item")).resolves.toBe(true);

		const [formats] = pasted;
		assert(formats);
		expect(formats).toStrictEqual({ "text/plain": content.text, "text/html": content.html });
		expect(writeText).not.toHaveBeenCalled();
		expect(success).toHaveBeenCalledWith("Copied 1 item");
	});

	it("falls back to the plain text where the rich write is refused", async () => {
		vi.stubGlobal("ClipboardItem", ClipboardItemStub);
		write.mockRejectedValue(new Error("NotAllowedError"));

		await expect(copyRichText(content, "Copied")).resolves.toBe(true);

		expect(writeText).toHaveBeenCalledWith(content.text);
	});

	it("tells the reader when nothing could be copied", async () => {
		vi.stubGlobal("ClipboardItem", ClipboardItemStub);
		write.mockRejectedValue(new Error("NotAllowedError"));
		writeText.mockRejectedValue(new Error("NotAllowedError"));
		const failure = vi.spyOn(toast, "error");

		await expect(copyRichText(content, "Copied")).resolves.toBe(false);

		expect(failure).toHaveBeenCalledWith("We could not copy that to the clipboard. Try again.");
	});
});
