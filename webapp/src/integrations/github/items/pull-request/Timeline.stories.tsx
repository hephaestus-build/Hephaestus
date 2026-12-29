import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Follow the people and events that changed a pull request. */
export const Default = meta.story({ render: () => <Sample ids={[259]} /> });
export const Issue = meta.story({ render: () => <Sample ids={[260]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[259]} register="compact" />,
});
