import { cn } from "cn";
import { Counter } from "./Counter";
import css from "@/integrations/gitlab/foundations/Colors.module.css";
import parts from "@/integrations/gitlab/foundations/SpacingAndShape.module.css";

export interface Tab {
	name: string;
	count?: number;
}
/** The selected tab in a captured view. The containing reference opens the live view. */
export function GitLabTabs({ tabs, active }: { tabs: readonly Tab[]; active: string }) {
	return (
		<ul className={cn(css.base, parts.tabs)} aria-label="Sections">
			{tabs.map((tab) => (
				<li key={tab.name} data-current={tab.name === active}>
					{tab.name}
					{tab.name === active && <span className="sr-only"> (selected)</span>}
					{tab.count !== undefined && <Counter count={tab.count} />}
				</li>
			))}
		</ul>
	);
}
