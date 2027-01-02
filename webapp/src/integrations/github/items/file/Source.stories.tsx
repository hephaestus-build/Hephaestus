import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Inspect source lines at a known revision. */
export const Default = meta.story({ render: () => <Sample ids={[297]} /> });
export const Excerpt = meta.story({ render: () => <Sample ids={[298]} /> });
export const BinaryFile = meta.story({ render: () => <Sample ids={[299]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[297]} register="compact" />,
});
