import { expect, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { settledPopup } from "@/stories/overlay";
import { expectTouchTarget } from "@/test/controls";

import { OUTCOME_DEFS } from "@/domain/reviews/outcome-defs";
import { StatusGlyph, StatusIcon, StatusLabel, StatusTooltip } from "./StatusTooltip";

const meta = preview.meta({
	component: StatusIcon,
	subcomponents: { StatusTooltip, StatusGlyph, StatusLabel },
	parameters: {
		docs: {
			description: {
				component: [
					"The label and the sentence of a status, in a tooltip over whatever stands for that status.",
					"**Use it** in one of its three forms. `StatusIcon` is the icon alone as a button. `StatusGlyph` is the icon as plain content, in a row that has one control. `StatusLabel` is the icon with its words. Use `StatusTooltip` itself around a trigger that you draw.\n**Not for** a status in a badge: use `StatusBadge`, or `ReviewStatusBadge` for a review. Not for an explanation that is not a status: use `InfoTip`.",
					"A screen reader hears the sentence as the description of the trigger. On `StatusIcon`, a tap opens and closes it, because only the icon tells one status from another.",
				].join("\n\n"),
			},
		},
		layout: "centered",
	},
	args: { def: OUTCOME_DEFS.NOT_MET },
});

/** Tab to the icon and the sentence opens; it is the registry's words, label first. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await userEvent.tab();
		const icon = canvas.getByRole("button", { name: "Not met" });
		await expect(icon).toHaveFocus();
		// 14 px of glyph; the pointer target is still the minimum.
		await expectTouchTarget(icon);
		const tooltip = await settledPopup();
		await expect(tooltip).toHaveTextContent(
			"Not met · The applicable practice standard is not met in the reviewed evidence.",
		);
	},
});

/** The icon in a row that is already a control. It takes no focus, and a screen reader hears the label. */
export const Glyph = meta.story({
	render: (args) => <StatusGlyph {...args} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not met")).toHaveClass("sr-only");
		await expect(canvas.getByTitle("Not met")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** The icon with its words, where the status is not an exception and needs no sentence. */
export const Label = meta.story({
	args: { def: OUTCOME_DEFS.MET },
	render: (args) => <StatusLabel {...args} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Met")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});
