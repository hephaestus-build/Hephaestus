import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Compare a branch with the default branch. */
export const Default = meta.story({ render: () => <Sample ids={[23]} /> });
export const History = meta.story({ render: () => <Sample ids={[246]} /> });
export const States = meta.story({ render: () => <Sample ids={[115, 116, 117, 118]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[23]} register="compact" />,
});

/** Show a branch name inline in prose. */
export const InlineName = meta.story({ render: () => <Sample ids={[286]} /> });
export const InlineNameOnPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[286]} register="compact" />,
});
