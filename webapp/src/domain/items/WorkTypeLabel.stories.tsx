import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { type WorkOption, WorkOptionsContext } from "@/domain/items/work-options";
import { kinds } from "@/stories/integrations/examples";

import { ITEM_KIND_VALUES } from "@/domain/items/item-kinds";

import { WorkTypeLabel } from "./WorkTypeLabel";

const meta = preview.meta({
	component: WorkTypeLabel,
	parameters: { layout: "padded" },
	args: { itemKind: "github.pull_request" },
});

export const Default = meta.story();

export const NativeAndSharedLabels = meta.story({
	render: () => (
		<div className="flex flex-col gap-2">
			<WorkOptionsContext value={kinds.filter((option) => option.provider === "GITLAB")}>
				<WorkTypeLabel itemKind="gitlab.merge_request" />
			</WorkOptionsContext>
			<WorkOptionsContext value={kinds.filter((option) => option.provider !== "QUILLROOM")}>
				<WorkTypeLabel itemKind="change" />
				<WorkTypeLabel itemKind="slack.thread" label="Threads" />
			</WorkOptionsContext>
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Merge request")).toBeVisible();
		await expect(canvas.getByText("Threads")).toBeVisible();
		await expect(canvas.getByText("Code change").parentElement).toHaveTextContent(
			"GitHub and GitLab",
		);
		await expect(
			canvas.getByText("Code change").parentElement?.querySelectorAll("svg"),
		).toHaveLength(2);
	},
});

const proposal = {
	key: "writing.proposal",
	statuses: [],
	provider: "WRITING",
	kind: "docs.proposal",
	name: { one: "proposal", many: "proposals" },
	group: "Documents",
	part: { one: "section", many: "sections" },
	roles: [],
	events: [],
	peopleRoles: [],
	onWork: [],
} satisfies WorkOption;

export const NamedByTheSource = meta.story({
	args: { itemKind: proposal.kind },
	decorators: [
		(Story) => (
			<WorkOptionsContext value={[proposal]}>
				<Story />
			</WorkOptionsContext>
		),
	],
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Proposal")).toBeVisible();
	},
});

export const EveryKind = meta.story({
	render: () => (
		<ul className="space-y-2 text-sm">
			{ITEM_KIND_VALUES.map((kind) => (
				<li key={kind}>
					<WorkTypeLabel itemKind={kind} />
				</li>
			))}
		</ul>
	),
	play: async ({ canvas }) => {
		// Every kind gets its own wording. A missing case falls through to the neutral label, which
		// reads fine on its own and is only wrong because another kind already says it.
		const labels = canvas.getAllByRole("listitem").map((item) => item.textContent.trim());
		await expect(new Set(labels).size).toBe(ITEM_KIND_VALUES.length);
	},
});

/**
 * A kind this build has never heard of takes the neutral glyph rather than borrowing another's, and
 * a generic name rather than its wire id.
 */
export const UnknownKind = meta.story({
	args: { itemKind: "scm.something_new" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Other work")).toBeVisible();
		await expect(canvas.queryByText(/scm\./u)).not.toBeInTheDocument();
	},
});

export const Missing = meta.story({
	args: { itemKind: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reviewed work")).toBeVisible();
	},
});
