import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Identify the repository and read its branch and file summary. */
export const Default = meta.story({ render: () => <Sample ids={[265]} /> });
export const Overview = meta.story({ render: () => <Sample ids={[33]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[265]} register="compact" />,
});
