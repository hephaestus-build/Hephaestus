import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Read completed and remaining tasks in Markdown. */
export const Default = meta.story({ render: () => <Sample ids={[36]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[36]} register="compact" />,
});
