import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Give a note or warning inside a Markdown comment. */
export const Default = meta.story({ render: () => <Sample ids={[300]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[300]} register="compact" />,
});

/** Explain a condition that affects an entire page. */
export const PageBanner = meta.story({ render: () => <Sample ids={[312]} /> });
export const PageBannerOnPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[312]} register="compact" />,
});
