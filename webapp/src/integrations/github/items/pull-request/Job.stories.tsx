import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Follow the steps of a job to the failing command. */
export const Default = meta.story({ render: () => <Sample ids={[301]} /> });
export const FailedJob = meta.story({ render: () => <Sample ids={[239]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[301]} register="compact" />,
});
