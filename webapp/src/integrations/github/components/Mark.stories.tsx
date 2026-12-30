import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Identify the provider when the context is clear. */
export const Default = meta.story({ render: () => <Sample ids={[1]} /> });
export const Wordmark = meta.story({ render: () => <Sample ids={[2, 3]} /> });
export const Icons = meta.story({ render: () => <Sample ids={[4, 8]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[1]} register="compact" />,
});
