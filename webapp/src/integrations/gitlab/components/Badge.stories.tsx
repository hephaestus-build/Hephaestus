import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

// Pair a short status with its meaning.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-05" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-05" />,
});
