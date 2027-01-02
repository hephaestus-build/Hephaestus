import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Show who made a change and when. */
export const Default = meta.story({ render: () => <Sample ids={[161]} /> });
export const PullRequest = meta.story({
	render: () => (
		<Sample ids={[150, 151, 152, 153, 154, 155, 156, 157, 158, 159, 160, 161, 162, 163]} />
	),
});
export const Issue = meta.story({
	render: () => <Sample ids={[164, 165, 166, 167, 168, 169, 170]} />,
});
export const Edits = meta.story({
	render: () => <Sample ids={[171, 172, 173, 174, 175, 176, 177, 178, 179]} />,
});
export const OtherChanges = meta.story({
	render: () => <Sample ids={[180, 181, 182, 183, 184, 185, 186, 187, 188]} />,
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[161]} register="compact" />,
});
