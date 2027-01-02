import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Distinguish code from the surrounding text. */
export const Default = meta.story({ render: () => <Sample ids={[278]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[278]} register="compact" />,
});

export const Typography = meta.story({ render: () => <Sample ids={[5]} /> });
