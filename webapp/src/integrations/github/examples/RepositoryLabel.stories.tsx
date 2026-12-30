import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Show labels chosen in a repository. */
export const Default = meta.story({ render: () => <Sample ids={[290]} /> });
export const Applied = meta.story({ render: () => <Sample ids={[29]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[290]} register="compact" />,
});
