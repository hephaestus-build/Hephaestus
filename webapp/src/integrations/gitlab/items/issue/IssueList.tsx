import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Counter } from "@/integrations/gitlab/components/Counter";
import {
	Label as IssueLabel,
	type LabelInfo,
	labelColors,
} from "@/integrations/gitlab/components/Label";
import { Weight } from "@/integrations/gitlab/foundations/glyphs";
import { GitLabIssueCard, type Plan } from "@/integrations/gitlab/items/pull-request/Work";
import { formatNumber } from "@/lib/numbers";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export interface IssueList {
	title: "Open" | "Closed" | LabelInfo;
	items: readonly Plan[];
}
export function GitLabIssueList({ list, register }: { list: IssueList; register: Register }) {
	const { title, items } = list;
	const weight = items.some((item) => item.weight !== undefined)
		? items.reduce((n, item) => n + (item.weight ?? 0), 0)
		: undefined;
	return (
		<div
			role="group"
			className={cn(css.base, css.lane, register === "compact" && css.dense)}
			aria-label={typeof title === "string" ? title : title.name}
			style={
				typeof title === "string" ? undefined : { "--gl-rail": labelColors(title.color).background }
			}
		>
			<div className={css.row}>
				{typeof title === "string" ? (
					<b>{title}</b>
				) : (
					<IssueLabel register={register} label={title} />
				)}
				<Counter count={items.length} />
				{weight !== undefined && (
					<span className={cn(css.pair, css.subtle)}>
						<Weight />
						<span className="sr-only">Total weight</span>
						{formatNumber(weight)}
					</span>
				)}
			</div>
			{items.length === 0 && <span className={css.subtle}>No issues</span>}
			{items.map((item) => (
				<GitLabIssueCard key={item.path + item.iid} register={register} item={item} />
			))}
		</div>
	);
}
