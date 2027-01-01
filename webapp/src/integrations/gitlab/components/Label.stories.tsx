import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

// Read the scope and value of a label together.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-27" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-27" />,
});
export const Unscoped = meta.story({ render: () => <GuideSample id="GL-31" /> });
export const Workflow = meta.story({ render: () => <GuideSample id="GL-28" /> });
export const Type = meta.story({ render: () => <GuideSample id="GL-29" /> });
