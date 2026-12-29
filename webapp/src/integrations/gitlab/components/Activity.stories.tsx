import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

// Read a system note with its actor and target.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-113" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-113" register="compact" />,
});
export const Opened = meta.story({ render: () => <GuideSample id="GL-100" /> });
export const Draft = meta.story({ render: () => <GuideSample id="GL-101" /> });
export const Ready = meta.story({ render: () => <GuideSample id="GL-102" /> });
export const Label = meta.story({ render: () => <GuideSample id="GL-121" /> });
export const Comment = meta.story({ render: () => <GuideSample id="GL-104" /> });
export const Applied = meta.story({ render: () => <GuideSample id="GL-106" /> });
export const Approved = meta.story({ render: () => <GuideSample id="GL-111" /> });
export const Revoked = meta.story({ render: () => <GuideSample id="GL-112" /> });
export const Canceled = meta.story({ render: () => <GuideSample id="GL-114" /> });
export const ManualJob = meta.story({ render: () => <GuideSample id="GL-126" /> });
export const PassedJob = meta.story({ render: () => <GuideSample id="GL-127" /> });
export const Deployed = meta.story({ render: () => <GuideSample id="GL-125" /> });
