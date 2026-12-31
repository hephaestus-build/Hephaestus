import { cn } from "cn";
import preview from "#.storybook/preview";
import { RepositoryLabel } from "@/integrations/github/components/RepositoryLabel";
import * as f from "@/integrations/github/foundations/fixtures";
import s from "@/integrations/github/foundations/Primer.module.css";

const repositoryLabelExample = () => (
	<div className={cn(s.base, s.group)}>
		<RepositoryLabel label={f.bug} />
		<RepositoryLabel label={f.help} />
		<RepositoryLabel label={f.docs} />
	</div>
);

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Show labels chosen in a repository. */
export const Default = meta.story({ render: () => repositoryLabelExample() });
export const Applied = meta.story({
	render: () => (
		<div className={cn(s.base, s.group)}>
			{f.labels.map((label) => (
				<RepositoryLabel key={label.name} label={label} />
			))}
		</div>
	),
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => repositoryLabelExample(),
});
