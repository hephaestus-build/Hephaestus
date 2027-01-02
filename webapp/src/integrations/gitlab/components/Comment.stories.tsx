import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

// Read an edited comment with its author and reactions.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-168" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-168" register="compact" />,
});
export const Pending = meta.story({ render: () => <GuideSample id="GL-161" /> });
export const Preview = meta.story({ render: () => <GuideSample id="GL-219" /> });
