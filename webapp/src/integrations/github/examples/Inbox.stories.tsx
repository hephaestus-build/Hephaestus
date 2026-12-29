import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** See which notifications still need a read. */
export const Default = meta.story({ render: () => <Sample ids={[263]} /> });
export const Empty = meta.story({ render: () => <Sample ids={[264]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[263]} register="compact" />,
});
