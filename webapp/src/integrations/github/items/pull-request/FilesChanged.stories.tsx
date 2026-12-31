import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import * as f from "@/integrations/github/foundations/fixtures";
import { tree } from "@/integrations/github/foundations/fixtures";
import { GitHubFilesChanged } from "@/integrations/github/items/pull-request/FilesChanged";
import w from "./Work.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

function ReviewExample({ register, split = false }: { register: Register; split?: boolean }) {
	return (
		<GitHubFilesChanged
			register={register}
			work={f.earlierPull}
			earlierRevision={f.workflow.sha}
			tree={tree}
			viewed={1}
			layout={split ? "split" : "unified"}
			diffs={[
				{ ...f.diff, thread: f.thread },
				{
					location: "test/overnight.ts",
					text: "@@ -0,0 +1,3 @@\n+test('00:20', () => {\n+  expect(serviceDay(0)).toEqual(monday)\n+})",
					changes: { additions: 3, deletions: 0 },
				},
				{
					location: "test/schedule.csv",
					text: "@@ -6,2 +6,3 @@\n 23:40,North\n+00:20,North\n 03:00,West",
					changes: { additions: 1, deletions: 0 },
				},
			]}
		/>
	);
}

const filesChangedExample = (r: Register) => <ReviewExample register={r} />;

const splitExample = (r: Register) => <ReviewExample register={r} split />;

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Read the file tree, patches and line comments together. */
export const Default = meta.story({
	render: () => filesChangedExample("native"),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("a53d2b1")).toBeVisible();
		await expect(canvas.getByText("+5")).toBeVisible();
		await expect(canvas.getAllByText("−1")).toHaveLength(2);
		await expect(canvas.getByText(/wants to merge 2 commits into/u)).toBeVisible();
	},
});
export const Split = meta.story({ render: () => splitExample("native") });
export const NarrowSplit = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => (
		<div className={s.base}>
			<div className={w.phone}>{splitExample("compact")}</div>
		</div>
	),
	play: async ({ canvas }) => {
		const [first, second] = canvas.getAllByText(/return departuresFor/u);
		await expect(first).toBeVisible();
		await expect(second).not.toBeVisible();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => filesChangedExample("compact"),
});
