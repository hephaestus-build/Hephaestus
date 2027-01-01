import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Identify a person or app and its relationship to the work. */
export const Default = meta.story({ render: () => <Sample ids={[190]} /> });
export const Roles = meta.story({ render: () => <Sample ids={[191, 192, 193, 194, 195, 196]} /> });
export const Groups = meta.story({ render: () => <Sample ids={[197, 200]} /> });
export const Automation = meta.story({ render: () => <Sample ids={[198, 199]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[190]} register="compact" />,
});
