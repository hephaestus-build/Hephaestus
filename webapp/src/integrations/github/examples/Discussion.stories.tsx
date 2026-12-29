import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Read the topic and answer in a discussion. */
export const Default = meta.story({ render: () => <Sample ids={[18]} /> });
export const States = meta.story({ render: () => <Sample ids={[107, 108, 109, 110, 111, 112]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[18]} register="compact" />,
});
