import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Link } from "@/integrations/gitlab/components/Link";
import { Mark } from "@/integrations/gitlab/components/Mark";
import { sources } from "@/integrations/gitlab/foundations/Lifecycle/catalog";
import * as x from "@/integrations/gitlab/foundations/Lifecycle/examples";
import { GitLabStages } from "@/integrations/gitlab/items/pull-request/Pipeline";
import { FoundationPair as Pair } from "./FoundationPair";
import { Epic, IssueTypeIssue, Pipeline } from "./glyphs";
import { Icons } from "./Icons";
import { glSize } from "./scale";
import css from "./Colors.module.css";
import docs from "@/integrations/gitlab/foundations/Lifecycle/guide.module.css";

/** Find the GitLab icon for a work item, action or state and compare its sizes. */
const meta = preview.meta({
	parameters: {
		layout: "fullscreen",
		docs: {
			description: {
				component: "Find the GitLab icon for a work item, action or state and compare its sizes.",
			},
		},
	},
});
export const Catalogue = meta.story({ render: () => <Icons /> });
export const FindByName = meta.story({
	render: () => <Icons />,
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByRole("searchbox");
		await userEvent.type(field, "eye-slash");
		await expect(canvas.getByText("Confidential issue")).toBeVisible();
		await expect(canvas.getAllByRole("listitem")).toHaveLength(1);
		await userEvent.click(canvas.getByRole("button", { name: "24 px" }));
		await expect(canvas.getByText(/icons at 24 px/u)).toBeVisible();
		await userEvent.clear(field);
		await userEvent.click(canvas.getByRole("button", { name: "16 px" }));
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <Icons />,
});

export const Sizes = meta.story({ render: () => <IconSizes /> });

function IconSizes() {
	return (
		<div className={docs.page}>
			<section className={docs.block}>
				<h2>Icons</h2>
				<p>
					The Tanuki identifies GitLab. An epic, an issue and a pipeline each have a different icon.
					Use 16 px in a row and 24 px in a pipeline graph.
				</p>
				<Pair>
					<div>
						{[glSize.micro, glSize.icon, glSize.large].map((size) => (
							<div key={size} className={css.row}>
								<code>{size} px</code>
								<Mark size={size} />
								<Epic size={size} />
								<IssueTypeIssue size={size} />
								<Pipeline size={size} />
							</div>
						))}
						<div className={css.row}>
							<GitLabStages stages={x.running.stages} register="compact" />
							<GitLabStages stages={x.running.stages} register="native" />
						</div>
					</div>
				</Pair>
			</section>
			<section className={docs.block}>
				<h2>Sources</h2>
				<div className={docs.links}>
					<Link href={sources.ciIcons}>Job icons</Link>
				</div>
			</section>
		</div>
	);
}
