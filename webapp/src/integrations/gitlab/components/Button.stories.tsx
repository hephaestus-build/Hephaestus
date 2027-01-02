import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";
import { Button } from "./Button";

// Run a local action in this guide.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-244" /> });
export const AddExamples = meta.story({
	render: () => <GuideSample id="GL-244" />,
	play: async ({ canvas, userEvent }) => {
		const add = canvas.getByRole("button", { name: "Add example" });
		await userEvent.click(add);
		await expect(canvas.getByText("1")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Reset" }));
		await expect(canvas.getByText("0")).toBeVisible();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-244" />,
});

export const Loading = meta.story({
	render: () => (
		<Button disabled loading>
			Saving
		</Button>
	),
});
export const Disabled = meta.story({ render: () => <Button disabled>Save</Button> });
export const Danger = meta.story({
	render: () => (
		<Button small variant="danger" disabled>
			Remove
		</Button>
	),
});
