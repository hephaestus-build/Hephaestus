import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Place an issue or draft in a project. */
export const Default = meta.story({ render: () => <Sample ids={[31]} /> });
export const Draft = meta.story({ render: () => <Sample ids={[32]} /> });
export const States = meta.story({ render: () => <Sample ids={[137, 138]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[31]} register="compact" />,
});
