import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Read a comment with the author, edit marker and reactions. */
export const Default = meta.story({ render: () => <Sample ids={[317]} /> });
export const Comment = meta.story({ render: () => <Sample ids={[21]} /> });
export const Excerpt = meta.story({ render: () => <Sample ids={[241]} /> });
export const MissingDescription = meta.story({ render: () => <Sample ids={[245]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[317]} register="compact" />,
});
