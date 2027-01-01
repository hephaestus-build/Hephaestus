import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Locate the files that changed and see which were viewed. */
export const Default = meta.story({ render: () => <Sample ids={[236]} /> });
export const RepositoryFile = meta.story({ render: () => <Sample ids={[34]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[236]} register="compact" />,
});
