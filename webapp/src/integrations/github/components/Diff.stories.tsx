import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Compare the old and new lines in a patch. */
export const Default = meta.story({ render: () => <Sample ids={[230]} /> });
export const Split = meta.story({ render: () => <Sample ids={[294]} /> });
export const WordChanges = meta.story({ render: () => <Sample ids={[235]} /> });
export const SelectedLines = meta.story({ render: () => <Sample ids={[248]} /> });
export const Excerpt = meta.story({ render: () => <Sample ids={[242]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[230]} register="compact" />,
});
