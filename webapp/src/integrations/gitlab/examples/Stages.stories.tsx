import { expect, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

// Read the order and status of stages in one row.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({
	render: () => <GuideSample id="GL-33" />,
	play: async ({ canvas, userEvent }) => {
		const test = canvas.getByRole("button", { name: "test · Running" });
		await userEvent.click(test);
		await expect(await screen.findByRole("tooltip")).toHaveTextContent("test · Running");
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(screen.queryByRole("tooltip")).toBeNull());
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-33" register="compact" />,
});
