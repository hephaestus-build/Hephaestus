import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Read release details next to the tag. */
export const Default = meta.story({ render: () => <Sample ids={[28]} /> });
export const States = meta.story({ render: () => <Sample ids={[133, 134, 135, 136]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[28]} register="compact" />,
});
