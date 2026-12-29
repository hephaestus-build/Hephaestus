import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

// Compare the proposed code with the current lines.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-162" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-162" register="compact" />,
});
export const Applied = meta.story({ render: () => <GuideSample id="GL-163" /> });
export const Outdated = meta.story({ render: () => <GuideSample id="GL-164" /> });
