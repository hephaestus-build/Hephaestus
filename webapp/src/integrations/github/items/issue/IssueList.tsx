import { IssueOpenedIcon, CheckIcon } from "@primer/octicons-react";
import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { GitHubBlankslate } from "@/integrations/github/components/Blankslate";
import { GitHubBreadcrumbs, type GitHubPath } from "@/integrations/github/components/Breadcrumbs";
import { Counter } from "@/integrations/github/components/Counter";
import { GitHubWorkRow, type GitHubIssue } from "@/integrations/github/items/pull-request/Work";
import c from "@/integrations/github/foundations/Layouts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

export function GitHubIssueList({
	place,
	items,
	open,
	closed,
	register = "native",
}: {
	place: GitHubPath;
	items: readonly GitHubIssue[];
	open: number;
	closed: number;
	register?: Register;
}) {
	return (
		<div className={cn(s.base, s.stack)}>
			<GitHubBreadcrumbs place={place} register={register} />
			<div className={s.box}>
				<div className={cn(s.head, s.group, c.totals)}>
					<span className={s.line}>
						<IssueOpenedIcon />
						Open <Counter count={open} />
					</span>
					<span className={s.line}>
						<CheckIcon />
						Closed <Counter count={closed} />
					</span>
				</div>
				{items.length === 0 ? (
					<GitHubBlankslate
						kind="search"
						title="No results"
						detail="Try changing the search filters."
						register={register}
					/>
				) : (
					items.map((item) => (
						<GitHubWorkRow
							key={item.number}
							work={item}
							repository={place.repository}
							register={register}
						/>
					))
				)}
			</div>
		</div>
	);
}
