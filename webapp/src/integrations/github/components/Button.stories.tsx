import { expect, screen } from "storybook/test";
import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";
import { changeSourceInput } from "@/stories/change-source-input";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Run an action in the current view. */
export const Default = meta.story({
	render: () => <Sample ids={[273]} />,
	play: async ({ canvas, userEvent }) => {
		const toggle = canvas.getByRole("button", { name: "Show details" });
		await expect(canvas.getByRole("button", { name: "Preparing download" })).toBeDisabled();
		await expect(toggle).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(toggle);
		await expect(toggle).toHaveAttribute("aria-expanded", "true");
		await expect(toggle).toHaveAttribute("aria-controls");
		await expect(canvas.getByText(/original comparison/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Hide details" }));
		await expect(canvas.queryByText(/original comparison/u)).toBeNull();
	},
});
export const Sizes = meta.story({
	render: () => <Sample ids={[274]} />,
	play: async ({ canvas, userEvent }) => {
		const trigger = await canvas.findByRole("button", { name: "Expand notes" });
		const notes = canvas.getByRole("button", { name: "View notes" });
		const { user } = changeSourceInput(userEvent);
		await user.click(notes);
		await expect(notes).toHaveFocus();
		await expect(trigger).toHaveAttribute("aria-expanded", "true");
		await user.keyboard("{Tab}");
		await expect(trigger).toHaveFocus();
		await expect(await screen.findByRole("tooltip")).toHaveTextContent("Collapse notes");
		await user.keyboard("{Escape}{Enter}");
		await expect(trigger).toHaveAttribute("aria-expanded", "false");
		await expect(canvas.queryByText(/port’s time zone/u)).toBeNull();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[273]} register="compact" />,
});
