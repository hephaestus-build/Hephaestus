import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

// Inspect a hunk and locate the selected line.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-160" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-160" register="compact" />,
});
export const OldLine = meta.story({ render: () => <GuideSample id="GL-185" /> });
export const Range = meta.story({
	render: () => <GuideSample id="GL-184" />,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "New lines 18 to 21" })).toBeVisible();
		await expect(canvas.getByText("Could we also cover a trailing space?")).toBeVisible();
	},
});
export const Conflict = meta.story({ render: () => <GuideSample id="GL-178" /> });
export const CodeOwners = meta.story({ render: () => <GuideSample id="GL-179" /> });
