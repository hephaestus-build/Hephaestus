import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Identify a workflow run, event and head revision. */
export const Default = meta.story({ render: () => <Sample ids={[26]} /> });
export const Job = meta.story({ render: () => <Sample ids={[39]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[26]} register="compact" />,
});
