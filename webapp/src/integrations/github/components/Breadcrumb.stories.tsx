import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Orient the reader in a repository, branch and path. */
export const Default = meta.story({ render: () => <Sample ids={[287]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[287]} register="compact" />,
});
