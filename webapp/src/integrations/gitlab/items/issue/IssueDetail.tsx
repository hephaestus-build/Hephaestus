import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { AvatarStack } from "@/integrations/gitlab/components/AvatarStack";
import type { Actor } from "@/integrations/gitlab/components/Identity";
import { GitLabReference } from "@/integrations/gitlab/components/Reference";
import { GitLabHeader, type Plan } from "@/integrations/gitlab/items/pull-request/Work";
import { GitLabLinkedItems, type Relation } from "./LinkedItems";
import { GitLabTaskList, type Task } from "./TaskList";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export function GitLabIssueDetail({
	item,
	goal,
	description,
	tasks,
	links,
	participants,
	register,
}: {
	item: Plan;
	goal: Plan;
	description: string;
	tasks: readonly Task[];
	links: readonly Relation[];
	participants: readonly Actor[];
	register: Register;
}) {
	return (
		<div className={cn(css.base, css.sections, register === "compact" && css.dense)}>
			<div className={css.row}>
				Parent{" "}
				<GitLabReference
					value={{ kind: goal.kind, iid: goal.iid, path: goal.path }}
					register={register}
				/>
				<bdi>{goal.title}</bdi>
			</div>
			<GitLabHeader item={item} register={register} />
			<p className={css.prose}>{description}</p>
			<GitLabTaskList items={tasks} register={register} />
			<GitLabLinkedItems links={links} register={register} />
			{participants.length > 0 && (
				<div className={css.row}>
					<b>Participants</b>
					<AvatarStack label="Participants" actors={participants} />
				</div>
			)}
		</div>
	);
}
