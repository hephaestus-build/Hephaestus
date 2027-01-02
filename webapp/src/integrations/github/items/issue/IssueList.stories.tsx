import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Read the results of an issue search. */
export const Default = meta.story({ render: () => <Sample ids={[309]} /> });
export const Empty = meta.story({ render: () => <Sample ids={[310]} /> });
export const MixedWork = meta.story({ render: () => <Sample ids={[261]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[309]} register="compact" />,
});
