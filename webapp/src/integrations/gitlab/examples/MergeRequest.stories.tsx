import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

// Follow a merge from a blocked check to a deployment pipeline.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-201" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-201" register="compact" />,
});
export const Ready = meta.story({ render: () => <GuideSample id="GL-202" /> });
export const Merged = meta.story({ render: () => <GuideSample id="GL-203" /> });
export const Dependency = meta.story({ render: () => <GuideSample id="GL-221" /> });
