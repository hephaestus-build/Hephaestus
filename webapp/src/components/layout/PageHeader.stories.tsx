import { Settings2 } from "lucide-react";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { PageHeader } from "./PageHeader";

const meta = preview.meta({
	component: PageHeader,
	decorators: [withStandardPage],
	tags: ["autodocs"],
	args: {
		icon: <Settings2 />,
		title: "Workspace settings",
		description: "Choose which features workspace members can use.",
	},
});

export const Default = meta.story();

export const WithAction = meta.story({
	args: {
		actions: <Button variant="outline">Manage access</Button>,
	},
});

export const LongContent = meta.story({
	args: {
		title: "Practice review settings for a workspace with a long display name",
		description:
			"Configure when reviews start, which work is included, and how review policy is inherited across the workspace.",
		actions: <Button variant="outline">Manage review access</Button>,
	},
	parameters: {
		chromatic: { viewports: [320, 768, 1440] },
	},
	globals: { viewport: { value: "reflow" } },
	play: expectNoPageOverflow,
});
