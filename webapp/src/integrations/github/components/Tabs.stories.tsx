import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Switch between unified and split views. */
export const Default = meta.story({
	render: () => <Sample ids={[284]} />,
	play: async ({ canvas, userEvent }) => {
		const unified = canvas.getByRole("radio", { name: "Unified" });
		const split = canvas.getByRole("radio", { name: "Split" });
		await expect(unified).toBeChecked();
		await userEvent.click(canvas.getByText("Split"));
		await expect(split).toBeChecked();
		await userEvent.keyboard("{ArrowLeft}");
		await expect(unified).toBeChecked();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[284]} register="compact" />,
});
