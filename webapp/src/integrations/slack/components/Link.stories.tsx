import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { sources } from "@/integrations/slack/foundations/Brand/sources";
import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Link } from "./Link";

const meta = preview.meta({
	component: Link,
	args: { text: "River route" },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Link") },
});
export const Default = meta.story();
export const Destination = meta.story({
	args: { text: "Use threads in Slack", href: sources.thread },
	play: async ({ canvas, userEvent }) => {
		await userEvent.tab();
		const link = canvas.getByRole("link", { name: /Use threads in Slack/u });
		await expect(link).toHaveFocus();
		await expect(link).toHaveAttribute("href", sources.thread);
	},
});
export const NoDestination = meta.story({ args: { href: "/local" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
