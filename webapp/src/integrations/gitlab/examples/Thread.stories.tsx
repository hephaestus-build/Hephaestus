import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

// Follow a line discussion from a suggestion to its resolution.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-165" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-165" register="compact" />,
});
export const Resolved = meta.story({ render: () => <GuideSample id="GL-180" /> });
export const Expanded = meta.story({ render: () => <GuideSample id="GL-166" /> });
