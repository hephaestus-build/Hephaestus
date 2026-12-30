import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

// Trace a production rollout and rollback by SHA.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-226" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-226" register="compact" />,
});
export const Rollback = meta.story({ render: () => <GuideSample id="GL-227" /> });
