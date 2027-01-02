import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Read numbered log output around a failure. */
export const Default = meta.story({ render: () => <Sample ids={[238]} /> });
export const Excerpt = meta.story({ render: () => <Sample ids={[244]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[238]} register="compact" />,
});
