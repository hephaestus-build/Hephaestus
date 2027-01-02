import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { GitLabBreadcrumb } from "@/integrations/gitlab/components/Breadcrumb";
import { GitLabIssueList, type IssueList } from "./IssueList";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export function GitLabIssueBoard({
	path,
	lists,
	register,
}: {
	path: readonly string[];
	lists: readonly IssueList[];
	register: Register;
}) {
	return (
		<div className={cn(css.base, css.sections, register === "compact" && css.dense)}>
			<GitLabBreadcrumb path={path} />
			<div
				className={css.board}
				role="region"
				aria-label="Issue lists"
				// oxlint-disable-next-line jsx-a11y/no-noninteractive-tabindex -- Read-only cards have no focus target for keyboard scrolling.
				tabIndex={0}
			>
				{lists.map((list) => (
					<GitLabIssueList
						key={typeof list.title === "string" ? list.title : list.title.name}
						list={list}
						register={register}
					/>
				))}
			</div>
		</div>
	);
}
