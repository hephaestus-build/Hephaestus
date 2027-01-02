import { cn } from "cn";
import { Progress, type TaskStatus } from "@/integrations/slack/components/Progress";
import b from "@/integrations/slack/foundations/blocks.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export interface TaskCard {
	title: string;
	status: TaskStatus;
	details?: string;
	output?: string;
}
export function Plan({ title, tasks }: { title: string; tasks: readonly TaskCard[] }) {
	return (
		<div className={cn(s.root, s.paper, s.inset, s.stack)}>
			<b>{title}</b>
			<ol>
				{tasks.map((task) => (
					<li className={b.task} key={task.title}>
						<div className={s.row}>
							<span className={s.grow}>{task.title}</span>
							<Progress status={task.status} />
						</div>
						{task.details !== undefined && <div className={s.meta}>{task.details}</div>}
						{task.output !== undefined && <div>{task.output}</div>}
					</li>
				))}
			</ol>
		</div>
	);
}
