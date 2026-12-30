import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Report what happened to a deployment in an environment. */
export const Default = meta.story({ render: () => <Sample ids={[27]} /> });
export const States = meta.story({
	render: () => <Sample ids={[122, 123, 124, 125, 126, 127, 128, 129, 130, 131, 132]} />,
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[27]} register="compact" />,
});
