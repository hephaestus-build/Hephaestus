import preview from "#.storybook/preview";
import { GitLabAlert } from "./Alert";

const alertExample = () => (
	<GitLabAlert
		variant="warning"
		title="Merge with caution"
		text="A maintainer bypassed a change request."
	/>
);

// Explain why a check needs attention.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => alertExample() });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => alertExample(),
});

export const Info = meta.story({
	render: () => <GitLabAlert variant="info" text="The pipeline is waiting for a runner." />,
});
export const ErrorMessage = meta.story({
	render: () => (
		<GitLabAlert
			variant="danger"
			title="Pipeline failed"
			text="The search test returned an empty term."
		/>
	),
});
export const Success = meta.story({
	render: () => (
		<GitLabAlert variant="success" title="Pipeline passed" text="The review app is available." />
	),
});
