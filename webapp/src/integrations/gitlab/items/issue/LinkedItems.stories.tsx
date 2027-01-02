import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";
import { GitLabLinkedItems } from "./LinkedItems";

// See which work is blocked and which items are related.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-190" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-190" register="compact" />,
});

export const Empty = meta.story({
	render: () => <GitLabLinkedItems register="native" links={[]} />,
});
