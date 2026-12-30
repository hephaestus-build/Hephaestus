import { cn } from "cn";
import { PlusIcon, SearchIcon, ChevronDownIcon, ArrowDownIcon } from "lucide-react";
import { Counter } from "@/integrations/slack/components/Counter";
import { CheckMark } from "@/integrations/slack/components/Option";
import { Dense, Detailed, Filters, Read } from "@/integrations/slack/foundations/glyphs";
import { icon } from "@/integrations/slack/foundations/metrics";
import a from "./activity.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export function ActivityViews({
	unread,
	dense = false,
	view = "All",
	selection,
}: {
	unread: number;
	dense?: boolean;
	selection?: { count: number; total: number };
	view?: "All" | "DMs" | "Mentions";
}) {
	const count = dense ? (selection?.count ?? 0) : 0;
	const checked = count > 0 && (count === selection?.total || "mixed");
	return (
		<div className={cn(s.root, a.top)}>
			<strong className={s.heading}>Activity</strong>
			<div className={a.views}>
				{(["All", "DMs", "Mentions"] as const).map((name) => (
					<span key={name} data-active={view === name}>
						{name}
						{view === name && <Counter kind="unread" count={unread} />}
					</span>
				))}
				<PlusIcon size={icon.standard} aria-hidden />
			</div>
			<div className={cn(s.row, a.filter)}>
				{dense && (
					<span className={a.select}>
						<CheckMark checked={checked} />
						<span className="sr-only">{count === 0 ? "Select all" : "Change selection"}</span>
						<ChevronDownIcon size={icon.small} aria-hidden />
					</span>
				)}
				{count > 0 ? (
					<>
						<b>
							{count} {count === 1 ? "Item" : "Items"} Selected
						</b>
						<span>
							<Read />
							Mark as Read
						</span>
						<span>Clear</span>
					</>
				) : (
					<>
						<span>
							<Read />
							Unreads
						</span>
						<span>
							<Filters />
							Filters
							<ChevronDownIcon size={icon.small} aria-hidden />
						</span>
						<SearchIcon aria-hidden size={icon.standard} />
						<ArrowDownIcon aria-hidden size={icon.standard} />
						<span className={a.layout}>
							<Detailed className={dense ? undefined : a.chosen} />
							<Dense className={dense ? a.chosen : undefined} />
							<span className="sr-only">{dense ? "Dense" : "Detailed"}</span>
						</span>
					</>
				)}
			</div>
		</div>
	);
}
