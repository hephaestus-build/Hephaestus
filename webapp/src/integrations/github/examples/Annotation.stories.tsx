import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Show the line and message reported by a check. */
export const Default = meta.story({ render: () => <Sample ids={[302]} /> });
export const WithPatch = meta.story({ render: () => <Sample ids={[247]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[302]} register="compact" />,
});
