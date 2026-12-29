import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Summarize the reactions on one comment. */
export const Default = meta.story({ render: () => <Sample ids={[35]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[35]} register="compact" />,
});
