import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Explain why a view has no content. */
export const Default = meta.story({ render: () => <Sample ids={[313]} /> });
export const Failed = meta.story({ render: () => <Sample ids={[314]} /> });
export const NoResults = meta.story({ render: () => <Sample ids={[310]} /> });
export const EmptyInbox = meta.story({ render: () => <Sample ids={[264]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[313]} register="compact" />,
});
