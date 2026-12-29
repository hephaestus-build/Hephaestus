import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";
import { SearchExample } from "@/integrations/github/foundations/Specimens";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Filter the labels in the current view. */
export const Default = meta.story({
	render: () => <Sample ids={[283]} />,
	play: async ({ canvas, userEvent }) => {
		const input = canvas.getByRole("searchbox", { name: "Filter labels" });
		await userEvent.type(input, "harbor");
		await expect(canvas.getByText("No labels found")).toBeVisible();
		await userEvent.clear(input);
		await expect(canvas.getByText("help wanted")).toBeVisible();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[283]} register="compact" />,
});

export const Disabled = meta.story({
	render: () => <SearchExample disabled />,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("searchbox")).toBeDisabled();
	},
});
