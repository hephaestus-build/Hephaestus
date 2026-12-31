import { expect, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { conversation, diff, feedback, header } from "./fixtures";
import { EvidenceReaderContext, type OwnReaderProps } from "./readers";
import { ResultEvidence } from "./ResultEvidence";
import { ResultExcerpt } from "./ResultExcerpt";

function ExampleReader({ request: { locator }, children }: OwnReaderProps) {
	switch (locator.piece) {
		case "COMMENT": {
			return children({ status: "ready", piece: feedback });
		}
		case "HEADER": {
			return children({ status: "ready", piece: header });
		}
		case "PROBLEM":
		case "QUESTION":
		case "CITATION":
		case "EXAMPLE": {
			return children({
				status: "ready",
				piece: locator.discussion === true ? conversation : diff,
			});
		}
	}
}

const meta = preview.meta({
	component: ResultEvidence,
	parameters: { layout: "padded" },
	args: {
		resultId: "e62ccf79-d064-4ad0-9c2a-a3683f8fc904",
		locator: { piece: "CITATION", index: 0 },
	},
	decorators: [
		(Story) => (
			<EvidenceReaderContext
				value={{ workspaceSlug: "harbor", reader: "lane", Reader: ExampleReader }}
			>
				<div className="mx-auto max-w-xl">
					<Story />
				</div>
			</EvidenceReaderContext>
		),
	],
});

/** The line and its discussion are separate reads. Closing the line discards both. */
export const OpenDiscussion = meta.story({
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Show context for citation 1" });
		await expect(canvas.queryByRole("figure")).toBeNull();
		await userEvent.tab();
		await userEvent.keyboard("{Enter}");
		await expect(trigger).toHaveAttribute("aria-expanded", "true");
		await expect(canvas.queryByText("Unresolved")).toBeNull();
		await userEvent.click(await canvas.findByRole("button", { name: "Show discussion" }));
		await expect(await canvas.findByText("Unresolved")).toBeVisible();
		await userEvent.click(trigger);
		await waitFor(async () => expect(canvas.queryByText("Unresolved")).toBeNull());
		await userEvent.click(trigger);
		await expect(await canvas.findByRole("button", { name: "Show discussion" })).toHaveAttribute(
			"aria-expanded",
			"false",
		);
	},
});

export const Phone = meta.story({
	args: {
		locator: { piece: "PROBLEM", problemId: "32fe597e-4439-4176-9f2d-cb1d3448a5e5", index: 1 },
	},
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Show context for citation 2" }));
		await expect(await canvas.findByRole("figure")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const OptionalWork = meta.story({
	args: { locator: { piece: "HEADER" } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByText(header.source.title)).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Show work details" }));
		await expect(await canvas.findByText(header.source.title)).toBeVisible();
	},
});

export const StoredWork = meta.story({
	args: { locator: { piece: "HEADER" } },
	render: ({ resultId }) => <ResultExcerpt resultId={resultId} piece="HEADER" />,
	play: async ({ canvas }) => {
		await expect(await canvas.findByText(header.source.title)).toBeVisible();
	},
});
export const Feedback = meta.story({
	args: { locator: { piece: "COMMENT" } },
	render: ({ resultId }) => <ResultExcerpt resultId={resultId} piece="COMMENT" />,
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("figure")).toBeVisible();
	},
});
