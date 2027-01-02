import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";
import { summaryControls } from "@/stories/change-source-input";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Read the conversation at the exact line under review. */
export const Default = meta.story({
	render: () => <Sample ids={[231]} />,
	play: async ({ canvas }) => {
		const suggestion = canvas.getByText("Suggested change");
		const context = canvas.getByText(/return departuresFor/u);
		await expect(canvas.getByText("New line 42")).toBeVisible();
		await expect(suggestion.compareDocumentPosition(context)).toBe(
			Node.DOCUMENT_POSITION_FOLLOWING,
		);
	},
});
export const Summary = meta.story({ render: () => <Sample ids={[20]} /> });
export const OriginalLine = meta.story({ render: () => <Sample ids={[295]} /> });
export const Suggestion = meta.story({ render: () => <Sample ids={[232]} /> });
export const Applied = meta.story({ render: () => <Sample ids={[296]} /> });
export const Outdated = meta.story({ render: () => <Sample ids={[233]} /> });
export const Resolved = meta.story({
	render: () => <Sample ids={[234]} />,
	play: async ({ canvas, userEvent }) => {
		const comment = canvas.getByText(/The first boat leaves/u);
		await expect(comment).not.toBeVisible();
		await expect(canvas.getByText("Applied")).toBeVisible();
		const summary = summaryControls(userEvent, canvas.getByText("Resolved"));
		await summary.click();
		await expect(comment).toBeVisible();
		await summary.pressEnter();
		await expect(comment).not.toBeVisible();
	},
});
export const States = meta.story({ render: () => <Sample ids={[63, 64, 65]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[231]} register="compact" />,
});
