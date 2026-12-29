import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Explain why a deployment is waiting and who can approve it. */
export const Default = meta.story({ render: () => <Sample ids={[303]} /> });
export const Approved = meta.story({ render: () => <Sample ids={[304]} /> });
export const Rejected = meta.story({ render: () => <Sample ids={[305]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[303]} register="compact" />,
});
