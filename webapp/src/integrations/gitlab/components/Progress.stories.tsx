import preview from "#.storybook/preview";
import { Progress } from "./Progress";

const progressExample = () => <Progress count={17} total={25} label="Closed issues" />;

// Show progress against a known total.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => progressExample() });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => progressExample(),
});

export const Info = meta.story({
	render: () => <Progress label="Tests passed" count={0} total={10} tone="info" />,
});
export const Danger = meta.story({
	render: () => <Progress label="Tests passed" count={4} total={10} tone="danger" />,
});
export const Warning = meta.story({
	render: () => <Progress label="Tests passed" count={4} total={10} tone="warning" />,
});
