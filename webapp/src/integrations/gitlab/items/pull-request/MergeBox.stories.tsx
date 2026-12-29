import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

// Explain what blocks a merge and which checks have overrides.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-173" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-173" register="compact" />,
});
export const Checking = meta.story({ render: () => <GuideSample id="GL-182" /> });
export const Bypassed = meta.story({ render: () => <GuideSample id="GL-181" /> });
export const Ready = meta.story({ render: () => <GuideSample id="GL-174" /> });
export const Automatic = meta.story({ render: () => <GuideSample id="GL-175" /> });
export const OnTrain = meta.story({ render: () => <GuideSample id="GL-176" /> });
export const Merged = meta.story({ render: () => <GuideSample id="GL-177" /> });
