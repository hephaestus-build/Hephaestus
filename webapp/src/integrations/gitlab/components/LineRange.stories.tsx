import preview from "#.storybook/preview";
import * as x from "@/integrations/gitlab/foundations/fixtures";
import { GitLabLineRange } from "./LineRange";

const lineRangeExample = () => <GitLabLineRange selection={x.testDiff.selection} />;

// Identify which side and lines a comment refers to.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => lineRangeExample() });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => lineRangeExample(),
});

export const RemovedLines = meta.story({
	render: () => <GitLabLineRange selection={{ side: "OLD", startLine: 80, endLine: 88 }} />,
});
export const SingleLine = meta.story({
	render: () => <GitLabLineRange selection={{ side: "NEW", startLine: 41, endLine: 41 }} />,
});
