import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** See the due date and progress toward a milestone. */
export const Default = meta.story({ render: () => <Sample ids={[30]} /> });
export const States = meta.story({ render: () => <Sample ids={[139, 140]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[30]} register="compact" />,
});
