import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

// Identify who requested a review and on which merge request.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-35" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-35" register="compact" />,
});
export const Snoozed = meta.story({ render: () => <GuideSample id="GL-91" /> });
export const Done = meta.story({ render: () => <GuideSample id="GL-92" /> });
