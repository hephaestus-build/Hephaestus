import { cn } from "cn";
import { InfoIcon } from "lucide-react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Avatar } from "@/integrations/slack/components/Avatar";
import { Badge } from "@/integrations/slack/components/Badge";
import { portrait, icon } from "@/integrations/slack/foundations/metrics";
import type { Person } from "@/integrations/slack/items/thread/Person";
import { StopTable, type Reading } from "@/integrations/slack/items/thread/Table";
import { Alert } from "./Alert";
import { Plan, type TaskCard } from "./Plan";
import v from "./views.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export function AppHome({
	app,
	tasks,
	rows,
	register = "native",
}: {
	app: Person;
	tasks: readonly TaskCard[];
	rows: readonly Reading[];
	register?: Register;
}) {
	return (
		<div className={cn(s.root, s.surface, v.panel)} data-register={register}>
			<div className={cn(s.row, v.appTitle)}>
				<Avatar person={app} size={portrait.reply} />
				<strong className={s.heading}>{app.name}</strong>
				<Badge kind="App" />
				<span className={s.grow} />
				<InfoIcon size={icon.heading} className={s.meta} aria-hidden />
			</div>
			<div className={v.tabs}>
				<span data-active="true">Home</span>
				<span>Messages</span>
				<span>About</span>
			</div>
			<Alert level="info" text="You’re looking at the last run for the river route." />
			<Plan title="Check the route after a reload" tasks={tasks} />
			{rows.length > 0 && <StopTable rows={rows} />}
		</div>
	);
}
