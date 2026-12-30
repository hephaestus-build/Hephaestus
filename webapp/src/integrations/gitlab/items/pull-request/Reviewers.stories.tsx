import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

import { expect, screen } from "storybook/test";

// Read each verdict beside the person who gave it.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({
	render: () => <GuideSample id="GL-38" />,
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByRole("button", { name: "Remy Ives · Changes requested" }),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Sol Neri · Approved" })).toBeVisible();
		await userEvent.tab();
		await expect(await screen.findByRole("tooltip")).toHaveTextContent(
			"Remy Ives · Changes requested",
		);
		await userEvent.keyboard("{Escape}");
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-38" register="compact" />,
});
export const StartedAndFailed = meta.story({ render: () => <GuideSample id="GL-138" /> });
export const Approved = meta.story({ render: () => <GuideSample id="GL-135" /> });
