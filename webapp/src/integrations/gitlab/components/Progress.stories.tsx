import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";
import { Progress } from "./Progress";

// Show progress against a known total.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-09" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-09" />,
});

export const Info = meta.story({
	render: () => <Progress label="Tests passed" count={0} total={10} tone="info" />,
});
export const Danger = meta.story({
	render: () => <Progress label="Tests passed" count={4} total={10} tone="danger" />,
});
export const Warning = meta.story({
	render: () => <Progress label="Tests passed" count={4} total={10} tone="warning" />,
});
