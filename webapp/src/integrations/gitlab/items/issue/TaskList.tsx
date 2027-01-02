import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { GitLabReference, type Reference } from "@/integrations/gitlab/components/Reference";
import { TaskDone, TaskList } from "@/integrations/gitlab/foundations/glyphs";
import { formatNumber } from "@/lib/numbers";
import tone from "@/integrations/gitlab/components/State.module.css";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export interface Task {
	text: string;
	done: boolean;
	reference?: Reference;
}
export function GitLabTaskList({
	items,
	register,
}: {
	items: readonly Task[];
	register: Register;
}) {
	const completed = items.filter((task) => task.done).length;
	return (
		<div className={cn(css.base, css.stack)}>
			<b>
				{formatNumber(completed)} of {formatNumber(items.length)} tasks completed
			</b>
			<ul className={css.stack}>
				{items.map((item) => (
					<li className={css.row} key={item.text}>
						{item.done ? <TaskDone className={tone.success} /> : <TaskList />}
						<span className="sr-only">{item.done ? "Completed" : "Incomplete"}</span>
						<span className={item.done ? css.finished : undefined}>{item.text}</span>
						{item.reference && <GitLabReference register={register} value={item.reference} />}
					</li>
				))}
			</ul>
		</div>
	);
}
