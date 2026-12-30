import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

// Trace a failed test through the jobs in its stage.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-204" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-204" register="compact" />,
});
export const Running = meta.story({ render: () => <GuideSample id="GL-205" /> });
export const Passed = meta.story({ render: () => <GuideSample id="GL-206" /> });
export const Blocked = meta.story({ render: () => <GuideSample id="GL-207" /> });
export const Production = meta.story({ render: () => <GuideSample id="GL-230" /> });
