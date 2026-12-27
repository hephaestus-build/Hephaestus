import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Badge } from "@/components/ui/badge";
import { expectNoPageOverflow } from "@/stories/reflow";
import { PracticeChange } from "./PracticeChange";

const current = { label: "Current", value: "Explain what changed and why." };
const proposed = { label: "Proposed", value: "Describe the risk and how you tested the change." };

const meta = preview.meta({
	component: PracticeChange,
	parameters: { layout: "padded" },
	args: { label: "Review criteria", versions: [current, proposed] },
});
export const TwoVersions = meta.story();
export const Conflict = meta.story({
	args: {
		badge: <Badge variant="warning">Conflict</Badge>,
		versions: [{ label: "Base", value: "Describe the change." }, current, proposed],
	},
});
export const Narrow = meta.story({
	...Conflict.input,
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const before = canvas.getByText(current.value).getBoundingClientRect();
		const after = canvas.getByText(proposed.value).getBoundingClientRect();
		await expect(after.top).toBeGreaterThan(before.bottom);
		await expectNoPageOverflow();
	},
});
