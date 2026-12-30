import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Compare issue and draft cards by project status. */
export const Default = meta.story({ render: () => <Sample ids={[262]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[262]} register="compact" />,
});
