import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { GitLabReference } from "@/integrations/gitlab/components/Reference";
import { State } from "@/integrations/gitlab/components/State";
import { GitLabClockIcon } from "@/integrations/gitlab/foundations/gitlab-icons";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import { GitLabStages } from "./Pipeline";
import { ci, type Pipeline } from "./pipeline-state";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

export function GitLabPipelineSummary({
	pipeline,
	register,
}: {
	pipeline: Pipeline;
	register: Register;
}) {
	const { id, source, result, sha, ref, stages, coverage, duration } = pipeline;
	const state = ci[result];
	const status = result === "blocked" ? "waiting for manual action" : state.label.toLowerCase();
	return (
		<div
			className={cn(
				css.base,
				css.panel,
				css.inset,
				css.summary,
				register === "compact" && css.dense,
			)}
		>
			<State decorative value={state} size={register === "compact" ? glSize.icon : glSize.large} />
			<div className={cn(css.grow, css.stack)}>
				<div className={css.row}>
					<b>
						{source === "Branch" ? "Pipeline" : `${source} pipeline`}{" "}
						<bdi className={css.link}>#{id}</bdi> {status}
					</b>
					{stages.length > 0 && <GitLabStages register={register} stages={stages} />}
				</div>
				<div className={cn(css.row, css.subtle)}>
					<span>
						for <GitLabReference value={{ kind: "commit", sha }} register={register} />
						{source === "Branch" && (
							<>
								{" "}
								on <bdi className={css.code}>{ref}</bdi>
							</>
						)}
					</span>
					{duration !== undefined && (
						<span className={css.pair}>
							<GitLabClockIcon size={glSize.inline} />
							<span className="sr-only">Duration</span>
							{duration}
						</span>
					)}
				</div>
				{coverage && (
					<span className={css.subtle}>Test coverage {coverage.percent.toFixed(2)}%</span>
				)}
			</div>
		</div>
	);
}
