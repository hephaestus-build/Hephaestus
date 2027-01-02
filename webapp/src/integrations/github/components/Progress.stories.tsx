import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Show measured progress toward a total. */
export const Default = meta.story({
	render: () => <Sample ids={[280]} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("progressbar", { name: "Viewed files · small" })).toHaveAttribute(
			"aria-valuetext",
			"0 of 4",
		);
		await expect(
			canvas.getByRole("progressbar", { name: "Viewed files · medium" }),
		).toHaveAttribute("aria-valuetext", "2 of 4");
		await expect(canvas.getByRole("progressbar", { name: "Viewed files · large" })).toHaveAttribute(
			"aria-valuetext",
			"4 of 4",
		);
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[280]} register="compact" />,
});
