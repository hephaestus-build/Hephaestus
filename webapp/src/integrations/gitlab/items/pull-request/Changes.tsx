import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { GitLabTabs } from "@/integrations/gitlab/components/Tabs";
import { GitLabChangedFiles, type ChangedFile } from "./ChangedFiles";
import { GitLabThread, type Thread } from "./Review";
import { GitLabHeader, type Change } from "./Work";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export function GitLabChanges({
	item,
	files,
	base,
	head,
	threads,
	register,
}: {
	item: Change;
	files: readonly ChangedFile[];
	base: string;
	head: string;
	threads: readonly Thread[];
	register: Register;
}) {
	return (
		<div className={cn(css.base, css.sections, register === "compact" && css.dense)}>
			<GitLabHeader item={item} register={register} />
			<GitLabTabs
				active="Changes"
				tabs={[
					{ name: "Overview", count: item.comments },
					{ name: "Commits" },
					{ name: "Pipelines" },
					{ name: "Changes", count: files.length },
				]}
			/>
			<GitLabChangedFiles files={files} base={base} head={head} register={register} />
			{threads.map((thread, i) => (
				<GitLabThread key={i} register={register} thread={thread} expanded />
			))}
		</div>
	);
}
