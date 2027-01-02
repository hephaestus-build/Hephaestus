import { cn } from "cn";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Badge } from "@/integrations/gitlab/components/Badge";
import { Counter } from "@/integrations/gitlab/components/Counter";
import { GitLabAvatar, type Actor } from "@/integrations/gitlab/components/Identity";
import { Label as IssueLabel, type LabelInfo } from "@/integrations/gitlab/components/Label";
import { health, todo, workflow } from "@/integrations/gitlab/components/library-states";
import { Progress } from "@/integrations/gitlab/components/Progress";
import { GitLabReference, referenceText } from "@/integrations/gitlab/components/Reference";
import { epic, issue, kinds, mergeRequest } from "@/integrations/gitlab/components/states";
import {
	GitLabCheckIcon,
	GitLabCommentsIcon,
} from "@/integrations/gitlab/foundations/gitlab-icons";
import * as icon from "@/integrations/gitlab/foundations/glyphs";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import { formatNumber } from "@/lib/numbers";
import { GitLabDiffStat } from "./DiffStat";
import { GitLabReviewers, type Reviewer } from "./GitLabReviewers";
import { ci, type Pipeline } from "./pipeline-state";
import { GitLabPipelineSummary } from "./PipelineSummary";
import { GitLabMergeBox, GitLabRules, type MergeBox, type ApprovalRule } from "./Review";
import tone from "@/integrations/gitlab/components/State.module.css";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

interface Entry {
	iid: number;
	title: string;
	path: string;
	author: Actor;
	age: string;
	labels?: readonly LabelInfo[];
	comments?: number;
	assignee?: Actor;
}
export interface Change extends Entry {
	kind: "mergeRequest";
	phase: keyof typeof mergeRequest;
	source?: string;
	target?: string;
	pipeline?: Pipeline;
	reviewers?: readonly Reviewer[];
	rules?: readonly ApprovalRule[];
	merge?: MergeBox;
	additions?: number;
	deletions?: number;
}
export interface Plan extends Entry {
	kind: Exclude<keyof typeof kinds, "mergeRequest">;
	phase: keyof typeof issue;
	weight?: number;
	due?: { text: string; overdue: boolean };
	confidential?: boolean;
	health?: keyof typeof health;
	status?: keyof typeof workflow;
	iteration?: string;
	milestone?: string;
}
export type Work = Plan | Change;

function phaseOf(item: Work) {
	if (item.kind === "mergeRequest") {
		return mergeRequest[item.phase];
	}
	return item.kind === "epic" ? epic[item.phase] : issue[item.phase];
}

function WorkTitle({ item }: { item: Work }) {
	const draft =
		item.kind === "mergeRequest" &&
		item.phase === "DRAFT" &&
		!/^(?:draft:|\[draft\]|\(draft\))/iu.test(item.title);
	return (
		<bdi dir="auto">
			{draft ? "Draft: " : ""}
			{item.title}
		</bdi>
	);
}

function Confidential({ item }: { item: Work }) {
	if (item.kind === "mergeRequest" || item.confidential !== true) {
		return null;
	}
	return (
		<span className={css.pair} role="img" aria-label="Confidential" title="Confidential">
			<icon.EyeSlash />
		</span>
	);
}
function PlanAttributes({ item, register }: { item: Plan; register: Register }) {
	return (
		<>
			{item.weight !== undefined && (
				<span className={css.pair}>
					<icon.Weight />
					<span className="sr-only">Weight</span>
					{formatNumber(item.weight)}
				</span>
			)}
			{item.due && (
				<span className={cn(css.pair, item.due.overdue && tone.danger)}>
					{item.due.overdue ? <icon.CalendarOverdue /> : <icon.Calendar />}
					{item.due.text}
				</span>
			)}

			{item.status && <Badge value={workflow[item.status]} register="compact" />}
			{item.health && <Badge value={health[item.health]} register={register} />}
			{item.iteration !== undefined && (
				<span className={css.pair}>
					<icon.Iteration />
					{item.iteration}
				</span>
			)}
			{item.milestone !== undefined && (
				<span className={css.pair}>
					<icon.Milestone />
					{item.milestone}
				</span>
			)}
		</>
	);
}

function Details({
	item,
	register,
	row = false,
}: {
	item: Work;
	register: Register;
	row?: boolean;
}) {
	return (
		<div className={cn(css.row, css.subtle, row && css.controls)}>
			{row && <Badge value={phaseOf(item)} register={register} textOnly />}
			{!row && item.kind !== "mergeRequest" && <PlanAttributes item={item} register={register} />}

			{item.kind === "mergeRequest" && (
				<>
					<GitLabDiffStat additions={item.additions} deletions={item.deletions} />
					{item.pipeline && <Badge value={ci[item.pipeline.result]} register="compact" />}
				</>
			)}
			{item.comments !== undefined && (
				<span className={css.pair}>
					<GitLabCommentsIcon />
					<span className="sr-only">Comments</span>
					{formatNumber(item.comments)}
				</span>
			)}
			{item.assignee && (
				<span className={css.pair}>
					<span className="sr-only">Assignee</span>
					<GitLabAvatar
						actor={item.assignee}
						size={register === "compact" ? glSize.icon : glSize.large}
					/>
				</span>
			)}
		</div>
	);
}

export function GitLabRow({ item, register }: { item: Work; register: Register }) {
	const Icon = kinds[item.kind].icon;
	return (
		<div className={cn(css.base, css.workRow, register === "compact" && css.dense)}>
			<div className={cn(css.stack, css.mainInfo)}>
				<div className={css.pair}>
					<Icon size={glSize.icon} />
					<Confidential item={item} />
					<b>
						<WorkTitle item={item} />
					</b>
				</div>
				<div className={cn(css.row, css.subtle)}>
					<bdi dir="ltr">{referenceText({ kind: item.kind, iid: item.iid, path: item.path })}</bdi>
					<span>
						· opened {item.age} by <bdi>{item.author.name}</bdi>
					</span>
					{item.kind === "mergeRequest" ? (
						item.target !== undefined && (
							<GitLabReference value={{ kind: "branch", name: item.target }} register={register} />
						)
					) : (
						<PlanAttributes item={item} register={register} />
					)}
					{item.labels?.map((label) => (
						<IssueLabel key={label.name} label={label} register={register} />
					))}
				</div>
			</div>
			<Details item={item} register={register} row />
		</div>
	);
}

export function GitLabHeader({ item, register }: { item: Work; register: Register }) {
	const compact = register === "compact";
	return (
		<div className={cn(css.base, css.header, compact && css.dense)}>
			<bdi dir="ltr" className={css.subtle}>
				{item.path} / {kinds[item.kind].label} <Confidential item={item} />{" "}
				{referenceText({ kind: item.kind, iid: item.iid })}
			</bdi>
			<div className={compact ? css.strong : css.title}>
				<WorkTitle item={item} />
			</div>
			<div className={css.row}>
				<Badge value={phaseOf(item)} register={register} textOnly />
				<span className={css.pair}>
					<GitLabAvatar actor={item.author} size={glSize.icon} />
					<bdi className={css.strong}>{item.author.name}</bdi>
				</span>
				{item.kind === "mergeRequest" && item.source !== undefined && item.target !== undefined ? (
					<>
						<span>requested to merge</span>
						<GitLabReference
							value={{ kind: "branch", name: item.source }}
							register={register}
						/>{" "}
						into{" "}
						<GitLabReference value={{ kind: "branch", name: item.target }} register={register} />
					</>
				) : (
					<span>opened {kinds[item.kind].label.toLowerCase()}</span>
				)}
				<span className={css.subtle}>{item.age}</span>
			</div>
			{item.labels && item.labels.length > 0 && (
				<div className={css.row}>
					{item.labels.map((label) => (
						<IssueLabel key={label.name} label={label} register={register} />
					))}
				</div>
			)}
			<Details item={item} register={register} />
		</div>
	);
}

export function GitLabIssueCard({
	item,
	register,
	blockedBy,
}: {
	item: Plan;
	register: Register;
	blockedBy?: readonly Plan[];
}) {
	const Icon = kinds[item.kind].icon;
	return (
		<div className={cn(css.base, css.panel, css.card, register === "compact" && css.dense)}>
			<div className={css.row}>
				{blockedBy && blockedBy.length > 0 && <icon.EntityBlocked className={tone.danger} />}
				<b className={css.grow}>
					<WorkTitle item={item} />
				</b>
			</div>
			{item.labels && item.labels.length > 0 && (
				<div className={cn(css.row, css.cardLabels)}>
					{item.labels.map((label) => (
						<IssueLabel key={label.name} label={label} register={register} />
					))}
				</div>
			)}
			<div className={cn(css.row, css.subtle)}>
				<span className={css.pair}>
					<Icon />
					<Confidential item={item} />
					<bdi dir="ltr">{referenceText({ kind: item.kind, iid: item.iid })}</bdi>
				</span>
				<PlanAttributes item={item} register={register} />
				{item.assignee && (
					<GitLabAvatar
						actor={item.assignee}
						size={register === "native" ? glSize.large : glSize.icon}
					/>
				)}
			</div>
			{blockedBy && blockedBy.length > 0 && (
				<div className={css.detail}>
					<b>Blocked by</b>
					{blockedBy.map((child) => (
						<span key={child.path + child.iid}>
							<GitLabReference register={register} value={{ kind: child.kind, iid: child.iid }} />{" "}
							<bdi>{child.title}</bdi>
						</span>
					))}
				</div>
			)}
		</div>
	);
}

export function GitLabMergeRequest({ item, register }: { item: Change; register: Register }) {
	const { pipeline, reviewers, rules, merge, ...header } = item;
	return (
		<div className={cn(css.base, css.sections, register === "compact" && css.dense)}>
			<GitLabHeader item={header} register={register} />
			{pipeline && <GitLabPipelineSummary pipeline={pipeline} register={register} />}
			{reviewers && <GitLabReviewers reviewers={reviewers} register={register} />}
			{rules && <GitLabRules rules={rules} register={register} />}
			{merge && <GitLabMergeBox box={merge} register={register} />}
			{merge?.kind === "merged" && merge.pipeline && (
				<GitLabPipelineSummary pipeline={merge.pipeline} register={register} />
			)}
		</div>
	);
}

export function GitLabPlan({
	item,
	items,
	register,
}: {
	item: Plan;
	items: readonly Plan[];
	register: Register;
}) {
	const closed = items.filter((child) => child.phase === "CLOSED").length;
	return (
		<div className={cn(css.base, css.sections, register === "compact" && css.dense)}>
			<GitLabHeader item={item} register={register} />
			<div className={css.panel}>
				<div className={css.bar}>
					<b>Child items</b>
					<Counter count={items.length} />
					{items.length > 0 && (
						<span className={cn(css.row, css.subtle)}>
							<GitLabCheckIcon />
							{formatNumber(closed)} of {formatNumber(items.length)} closed
						</span>
					)}
				</div>
				{items.map((child) => (
					<GitLabRow key={child.path + child.iid} item={child} register={register} />
				))}
			</div>
		</div>
	);
}

export function GitLabMilestone({
	title,
	closed,
	total,
	dates,
	register,
}: {
	title: string;
	closed: number;
	total: number;
	dates: string;
	register: Register;
}) {
	return (
		<div className={cn(css.base, css.stack)}>
			<div className={css.row}>
				<icon.Milestone />
				<b>{title}</b>
				<span className={css.subtle}>{dates}</span>
			</div>
			{total > 0 && <Progress label={title} count={closed} total={total} />}
			<div className={css.subtle}>
				{formatNumber(closed)} of {formatNumber(total)} closed
				{total > 0 && register === "native"
					? ` · ${Math.round((closed / total) * 100)}% complete`
					: ""}
			</div>
		</div>
	);
}

export function GitLabTodo({
	actor,
	item,
	phase,
	register,
}: {
	actor: Actor;
	item: Change;
	phase: keyof typeof todo;
	register: Register;
}) {
	return (
		<div className={cn(css.base, css.inset, css.panel, register === "compact" && css.dense)}>
			<GitLabAvatar actor={actor} size={register === "compact" ? glSize.icon : glSize.profile} />
			<div className={cn(css.stack, css.grow)}>
				<div>
					<b>{actor.name}</b> requested your review
				</div>
				<span>
					<GitLabReference
						value={{ kind: item.kind, iid: item.iid, path: item.path }}
						register={register}
					/>{" "}
					<WorkTitle item={item} />
				</span>
			</div>
			<Badge value={todo[phase]} register={register} />
		</div>
	);
}
