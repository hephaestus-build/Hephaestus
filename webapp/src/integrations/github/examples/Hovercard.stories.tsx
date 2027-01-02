import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Preview a work reference without leaving the current page. */
export const Default = meta.story({ render: () => <Sample ids={[252]} /> });
export const Issue = meta.story({ render: () => <Sample ids={[253]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[252]} register="compact" />,
});
