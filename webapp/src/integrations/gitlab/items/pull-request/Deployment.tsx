import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Badge } from "@/integrations/gitlab/components/Badge";
import { GitLabAvatar, type Actor } from "@/integrations/gitlab/components/Identity";
import { GitLabReference } from "@/integrations/gitlab/components/Reference";
import { Timestamp } from "@/integrations/gitlab/components/Timestamp";
import { History, Deployments } from "@/integrations/gitlab/foundations/glyphs";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import { ci } from "./pipeline-state";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export interface Deployment {
	id: number;
	sha: string;
	ref: string;
	by: Actor;
	age: string;
	result: "created" | "running" | "success" | "failed" | "canceled" | "blocked";
	rollbackTo?: number;
}
export function GitLabDeployment({ entry, register }: { entry: Deployment; register: Register }) {
	const { id, sha, ref, by, age, result, rollbackTo } = entry;
	return (
		<div className={cn(css.base, css.workRow, register === "compact" && css.dense)}>
			{rollbackTo === undefined ? <Deployments /> : <History />}
			<div className={cn(css.stack, css.grow)}>
				<div className={css.row}>
					<b>Deployment #{id}</b>
					<Badge register={register} value={ci[result]} />
					{rollbackTo !== undefined && <span>Rollback to #{rollbackTo}</span>}
				</div>
				<div className={css.row}>
					<GitLabReference register={register} value={{ kind: "commit", sha }} />
					<GitLabReference register={register} value={{ kind: "branch", name: ref }} />
				</div>
				<div className={css.row}>
					<GitLabAvatar actor={by} size={glSize.icon} />
					<bdi>{by.name}</bdi>
					<Timestamp age={age} />
				</div>
			</div>
		</div>
	);
}
