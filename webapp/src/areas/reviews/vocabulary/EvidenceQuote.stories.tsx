import { expect, fn, spyOn } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";
import { EvidenceQuote } from "./EvidenceQuote";

const meta = preview.meta({
	component: EvidenceQuote,
	parameters: { layout: "padded" },
});

const writeText = fn(async (_text: string) => {
	await Promise.resolve();
});

/** Keep a quoted message literal, even if it contains markup or a link. */
export const LongMessage = meta.story({
	args: {
		quote:
			"I’ll test the group fare by noon.\n<https://example.invalid/fares/acceptance/groups-of-six?branch=summer-timetable|Test plan>",
	},
	globals: { viewport: { value: "reflow" } },
	beforeEach: () => {
		const clipboard = spyOn(navigator.clipboard, "writeText").mockImplementation(writeText);
		return () => clipboard.mockRestore();
	},
	play: async ({ canvas, args, userEvent }) => {
		const passage = canvas.getByRole("blockquote");
		await expect(passage).toHaveAttribute("data-agent-hidden");
		await expect(passage.textContent).toBe(args.quote);
		await expect(canvas.queryByRole("link")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Copy passage" }));
		await expect(writeText).toHaveBeenCalledWith(args.quote);
		await expectNoPageOverflow();
	},
});
