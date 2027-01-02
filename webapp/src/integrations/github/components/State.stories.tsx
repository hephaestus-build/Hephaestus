import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Pair each state with its work kind and icon. */
export const Default = meta.story({ render: () => <Sample ids={[6]} /> });
export const Small = meta.story({ render: () => <Sample ids={[272]} /> });
export const PullRequest = meta.story({ render: () => <Sample ids={[40, 41, 42, 43, 44]} /> });
export const Issue = meta.story({ render: () => <Sample ids={[92, 93, 94, 95, 96, 97]} /> });
export const IssueStatus = meta.story({
	render: () => <Sample ids={[98, 99, 100, 101, 102, 103, 104]} />,
});
export const Conversation = meta.story({ render: () => <Sample ids={[105, 106, 113, 114]} /> });
export const Unknown = meta.story({ render: () => <Sample ids={[141]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[6]} register="compact" />,
});
