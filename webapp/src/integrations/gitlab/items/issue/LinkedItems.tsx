import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Counter } from "@/integrations/gitlab/components/Counter";
import { Related, EntityBlocked } from "@/integrations/gitlab/foundations/glyphs";
import { GitLabRow, type Plan } from "@/integrations/gitlab/items/pull-request/Work";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export interface Relation {
	relation: "Blocks" | "Is blocked by" | "Relates to";
	item: Plan;
}
export function GitLabLinkedItems({
	links,
	register,
}: {
	links: readonly Relation[];
	register: Register;
}) {
	return (
		<div className={cn(css.base, css.panel, register === "compact" && css.dense)}>
			<div className={css.bar}>
				<Related />
				<b>Linked items</b>
				<Counter count={links.length} />
			</div>
			{links.map(({ relation, item }) => (
				<div key={item.path + item.iid}>
					<div className={cn(css.rule, css.subtle)}>
						<span className={css.pair}>
							{relation === "Relates to" ? <Related /> : <EntityBlocked />}
							{relation}
						</span>
					</div>
					<GitLabRow item={item} register={register} />
				</div>
			))}
		</div>
	);
}
