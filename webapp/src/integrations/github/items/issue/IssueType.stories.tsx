import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Identify an organization’s issue type. */
export const Default = meta.story({ render: () => <Sample ids={[289]} /> });
export const Applied = meta.story({ render: () => <Sample ids={[251]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[289]} register="compact" />,
});
