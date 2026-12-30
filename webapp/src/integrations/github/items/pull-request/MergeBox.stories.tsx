import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Explain what still blocks the merge. */
export const Default = meta.story({ render: () => <Sample ids={[255]} /> });
export const Conflicts = meta.story({ render: () => <Sample ids={[256]} /> });
export const AutoMerge = meta.story({ render: () => <Sample ids={[257]} /> });
export const MergeStates = meta.story({
	render: () => <Sample ids={[45, 46, 47, 48, 49, 50, 51, 52, 53]} />,
});
export const Decision = meta.story({ render: () => <Sample ids={[60, 61, 62]} /> });
export const Checks = meta.story({ render: () => <Sample ids={[24, 72, 73, 74, 75, 76]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[255]} register="compact" />,
});
