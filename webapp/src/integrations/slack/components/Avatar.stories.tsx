import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Avatar } from "./Avatar";

const meta = preview.meta({
	component: Avatar,
	args: { person: x.iza },
	decorators: [sampleSurface],
	parameters: { layout: "centered", docs: partDocs("Avatar") },
});
export const Default = meta.story();
export const Active = meta.story({ args: { presence: "Active" } });
export const Away = meta.story({ args: { person: x.nori, presence: "Away" } });
export const External = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { person: x.external },
});
export const Reply = meta.story({ args: { person: x.teo, size: 24 } });
export const App = meta.story({ args: { person: x.app } });

export const Initials = meta.story({
	args: { person: { name: "Sam Rivera" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("SR")).toBeVisible();
	},
});
