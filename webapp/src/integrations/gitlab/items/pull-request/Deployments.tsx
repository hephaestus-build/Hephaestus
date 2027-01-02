import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Badge } from "@/integrations/gitlab/components/Badge";
import { GitLabBreadcrumb } from "@/integrations/gitlab/components/Breadcrumb";
import { Counter } from "@/integrations/gitlab/components/Counter";
import { Environment } from "@/integrations/gitlab/foundations/glyphs";
import { environments } from "@/integrations/gitlab/items/repository/Project";
import { GitLabDeployment, type Deployment } from "./Deployment";
import type { Pipeline } from "./pipeline-state";
import { GitLabPipelineSummary } from "./PipelineSummary";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export function GitLabDeployments({
	environment,
	phase,
	entries,
	pipeline,
	register,
}: {
	environment: string;
	phase: keyof typeof environments;
	entries: readonly Deployment[];
	pipeline?: Pipeline;
	register: Register;
}) {
	return (
		<div className={cn(css.base, css.sections, register === "compact" && css.dense)}>
			<GitLabBreadcrumb path={["Operate", "Environments", environment]} />
			<div className={css.row}>
				<Environment />
				<bdi className={css.title}>{environment}</bdi>
				<Badge value={environments[phase]} register={register} />
			</div>
			{pipeline && <GitLabPipelineSummary register={register} pipeline={pipeline} />}
			<div className={css.panel}>
				<div className={css.bar}>
					<b>Deployments</b>
					<Counter count={entries.length} />
				</div>
				{entries.map((item) => (
					<GitLabDeployment key={item.id} entry={item} register={register} />
				))}
			</div>
		</div>
	);
}
