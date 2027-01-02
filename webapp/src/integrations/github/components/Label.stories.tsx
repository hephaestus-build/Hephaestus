import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Add a short role, category or visibility marker. */
export const Default = meta.story({ render: () => <Sample ids={[276]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[276]} register="compact" />,
});
