import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Inspect the subject, authors and short commit hash. */
export const Default = meta.story({ render: () => <Sample ids={[22]} /> });
export const CoAuthors = meta.story({ render: () => <Sample ids={[204]} /> });
export const History = meta.story({ render: () => <Sample ids={[240]} /> });
export const Signatures = meta.story({ render: () => <Sample ids={[119, 120, 121]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[22]} register="compact" />,
});
