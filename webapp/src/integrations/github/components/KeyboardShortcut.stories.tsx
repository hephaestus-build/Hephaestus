import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Describe a key sequence or chord. */
export const Default = meta.story({ render: () => <Sample ids={[277]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[277]} register="compact" />,
});
