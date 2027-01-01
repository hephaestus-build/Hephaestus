import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";
import { GitLabLineRange } from "./LineRange";

// Identify which side and lines a comment refers to.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-159" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-159" />,
});

export const RemovedLines = meta.story({
	render: () => <GitLabLineRange selection={{ side: "OLD", startLine: 80, endLine: 88 }} />,
});
export const SingleLine = meta.story({
	render: () => <GitLabLineRange selection={{ side: "NEW", startLine: 41, endLine: 41 }} />,
});
