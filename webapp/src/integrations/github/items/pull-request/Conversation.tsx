import { cn } from "cn";
import type { ReactElement } from "react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { GitHubComment, type GitHubCommentData } from "@/integrations/github/components/Comment";
import { GitHubIdentity } from "@/integrations/github/components/Identity";
import {
	GitHubMergeBox,
	GitHubReviewers,
	type GitHubMergeData,
	type GitHubReviewer,
} from "./MergeBox";
import { GitHubTimeline, type GitHubEventData } from "./Timeline";
import { GitHubPullHeader, GitHubWorkLabels, type GitHubPull } from "./Work";
import c from "@/integrations/github/foundations/Layouts.module.css";
import s from "@/integrations/github/foundations/Primer.module.css";

interface Props {
	work?: GitHubPull;
	description: GitHubCommentData<string | ReactElement>;
	reviews?: readonly GitHubReviewer[];
	events?: readonly GitHubEventData[];
	merge?: GitHubMergeData;
	register?: Register;
}
export function GitHubConversation({
	work,
	description,
	reviews,
	events,
	merge,
	register = "native",
}: Props) {
	const assignees = work?.assignees;
	const showSidebar = reviews ?? assignees ?? work?.labels;
	return (
		<div className={cn(s.base, s.frame, s.stack)}>
			{work && <GitHubPullHeader work={work} register={register} />}
			<div
				className={showSidebar ? c.columns : undefined}
				data-compact={register === "compact" || undefined}
			>
				<div className={cn(s.stack, c.conversation)}>
					<GitHubComment comment={description} register={register} />
					{events && <GitHubTimeline events={events} register={register} />}
					{merge && <GitHubMergeBox data={merge} register={register} />}
				</div>
				{showSidebar && (
					<div className={cn(c.sidebar, s.stack)}>
						{reviews && <GitHubReviewers people={reviews} register={register} />}
						{assignees && (
							<div className={s.stack}>
								<b>Assignees</b>
								{assignees.length === 0 ? (
									<span>No one assigned</span>
								) : (
									assignees.map((actor) => (
										<GitHubIdentity key={actor.login} actor={actor} register={register} />
									))
								)}
							</div>
						)}
						{work?.labels && (
							<div className={s.stack}>
								<b>Labels</b>
								{work.labels.length === 0 ? (
									<span>None yet</span>
								) : (
									<div className={s.line}>
										<GitHubWorkLabels work={work} />
									</div>
								)}
							</div>
						)}
					</div>
				)}
			</div>
		</div>
	);
}
