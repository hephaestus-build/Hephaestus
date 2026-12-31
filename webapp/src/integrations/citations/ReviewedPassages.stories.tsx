import type { ComponentProps } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import type { EvidencePiece } from "@/api/types.gen";
import { formatDate } from "@/lib/dates";
import { expectNoPageOverflow } from "@/stories/reflow";
import { EvidenceReaderContext, type EvidenceState } from "./readers";
import { ReviewedPassages } from "./ResultEvidence";
import {
	priorId,
	nextId,
	problemId,
	first,
	second,
	readPair,
	original,
	revision,
} from "./reviewed-fixtures";

function pair(a: EvidencePiece, b: EvidencePiece | EvidenceState) {
	const Reader = readPair(a, b);
	return function Pair(args: ComponentProps<typeof ReviewedPassages>) {
		return (
			<EvidenceReaderContext value={{ workspaceSlug: "harbor", reader: "lane", Reader }}>
				<ReviewedPassages {...args} />
			</EvidenceReaderContext>
		);
	};
}

const earlier = {
	request: { resultId: priorId, locator: { piece: "PROBLEM", problemId, index: 0 } },
	version: first.version,
	label: `${formatDate(first.observedAt)} · Not met`,
} as const;
const later = {
	request: { resultId: nextId, locator: { piece: "CITATION", index: 0 } },
	version: second.version,
	label: `${formatDate(second.observedAt)} · Met`,
} as const;
const meta = preview.meta({
	component: ReviewedPassages,
	parameters: {
		layout: "padded",
		docs: {
			description: {
				component:
					"Two invented observations of the same problem supply their dates and outcomes. Opening the comparison reads each exact occurrence again. The later observation supplies Met independently of whether it lists a problem.",
			},
		},
	},
	args: { item: first.source, earlier, later },
	render: pair(first, second),
});

/** Both patches started from a flat discount. The two reviews differ by one operator. */
export const SameLine = meta.story({
	render: pair(
		{
			...first,
			hunk: "",
			lines: [
				{ oldLine: 43, text: "  return 10;" },
				{ newLine: 43, text: "  return size > 6 ? 10 : 0;" },
			],
		},
		{
			...second,
			hunk: "",
			lines: [
				{ oldLine: 43, text: "  return 10;" },
				{ newLine: 43, text: "  return size >= 6 ? 10 : 0;" },
			],
		},
	),
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByRole("figure")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Compare reviewed passages" }));
		const frame = await canvas.findByRole("figure");
		await expect(await canvas.findByText("src/fares.ts:43")).toBeVisible();
		await expect(frame).toHaveTextContent("return size > 6 ? 10 : 0;");
		await expect(frame).toHaveTextContent("return size >= 6 ? 10 : 0;");
		await expect(frame).not.toHaveTextContent("return 10;");
		await expectNoPageOverflow();
	},
});

/** The first instruction names only departure. The revision also places a date at arrival. */
export const DocumentRevisions = meta.story({
	args: {
		item: original.source,
		earlier: { ...earlier, version: original.version },
		later: { ...later, version: revision.version },
	},
	render: pair(original, revision),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Compare reviewed passages" }));
		await expect(await canvas.findByText(original.quote)).toBeVisible();
		await expect(await canvas.findByText(revision.quote)).toBeVisible();
		await expect(canvas.getByText(later.label)).toBeVisible();
	},
});

export const ChangedVersion = meta.story({
	args: { later: { ...later, version: "different-version" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Compare reviewed passages" }));
		await expect(await canvas.findByText("This evidence isn’t available.")).toBeVisible();
		await expect(canvas.queryByRole("figure")).toBeNull();
		await expect(canvas.queryByText(later.label)).toBeNull();
	},
});

export const WithdrawnPassage = meta.story({
	render: pair(first, { kind: "UNAVAILABLE" }),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Compare reviewed passages" }));
		await expect(await canvas.findByText("This evidence isn’t available.")).toBeVisible();
		await expect(canvas.queryByRole("figure")).toBeNull();
	},
});

export const Loading = meta.story({
	render: pair(first, { status: "loading" }),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Compare reviewed passages" }));
		await expect(await canvas.findByText("Loading evidence…")).toHaveAttribute("role", "status");
		await expect(canvas.queryByText(earlier.label)).toBeNull();
	},
});

const retry = fn();

export const LaterReadFailed = meta.story({
	render: pair(first, { status: "error", error: { status: 503 }, onRetry: retry, pending: false }),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Compare reviewed passages" }));
		await expect(canvas.queryByRole("figure")).toBeNull();
		await userEvent.click(await canvas.findByRole("button", { name: /^Retry/u }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});

export const WrongWork = meta.story({
	args: { item: { ...first.source, id: "94" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Compare reviewed passages" }));
		await expect(await canvas.findByText("This evidence isn’t available.")).toBeVisible();
		await expect(canvas.queryByRole("figure")).toBeNull();
	},
});
