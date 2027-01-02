import { cn } from "cn";
import {
	CheckIcon,
	ChevronDownIcon,
	CircleCheckIcon,
	HistoryIcon,
	MessageCircleIcon,
	SquareIcon,
} from "lucide-react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Avatar as Photo } from "@/integrations/slack/components/Avatar";
import { Canvas, Filters, List } from "@/integrations/slack/foundations/glyphs";
import { icon, portrait } from "@/integrations/slack/foundations/metrics";
import {
	type Body,
	RichText,
	SlackMessage,
	type PostedMessage,
} from "@/integrations/slack/items/thread/Message";
import type { Person } from "@/integrations/slack/items/thread/Person";
import c from "./canvas.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export interface Task {
	name: string;
	done: boolean;
	assignee?: Person;
	due?: string;
}
export interface CanvasInfo {
	title: string;
	emoji?: string;
	access?: "View only" | "Can edit" | "Can comment";
	collaborators?: readonly Person[];
	revision?: { editor: Person; time: string };
	heading?: string;
	text: Body;
	tasks?: readonly Task[];
	comment?: { message: PostedMessage; resolved: boolean };
}

function Completion({ done }: { done: boolean }) {
	return (
		<span className={c.completion}>
			{done ? (
				<CircleCheckIcon size={icon.standard} aria-hidden className={s.green} />
			) : (
				<SquareIcon size={icon.inline} aria-hidden className={s.meta} />
			)}
			<span className="sr-only">{done ? "Completed" : "Not completed"} </span>
		</span>
	);
}
function TaskName({ task }: { task: Task }) {
	return <span className={s.grow}>{task.done ? <s>{task.name}</s> : task.name}</span>;
}
function Assignee({ person, size }: { person: Person; size: number }) {
	return (
		<span className={s.line}>
			<Photo person={person} size={size} />
			{person.name}
		</span>
	);
}

function Tasks({ tasks }: { tasks: readonly Task[] }) {
	return (
		<ul>
			{tasks.map((task) => (
				<li className={c.task} key={task.name}>
					<Completion done={task.done} />
					<TaskName task={task} />
					{task.assignee && <Assignee person={task.assignee} size={portrait.chip} />}
					{task.due !== undefined && <small>{task.due}</small>}
				</li>
			))}
		</ul>
	);
}

export function SlackList({
	title,
	tasks,
	register = "native",
}: {
	title: string;
	tasks: readonly Task[];
	register?: Register;
}) {
	return (
		<div
			data-register={register}
			className={cn(s.root, s.stack, register === "native" && [s.paper, s.inset])}
		>
			<div className={s.row}>
				<List />
				<b>{title}</b>
				<small>List</small>
			</div>
			<div className={s.row}>
				<span className={cn(s.line, c.view)}>
					All items <ChevronDownIcon size={icon.meta} aria-hidden />
				</span>
				<span className={s.meta}>
					<Filters /> Filters
				</span>
			</div>
			<div className={c.list}>
				<table aria-label={title}>
					<thead>
						<tr>
							<th scope="col">
								<SquareIcon size={icon.inline} aria-hidden />
								<span className="sr-only">Completion</span>
							</th>
							<th scope="col">Name</th>
							<th scope="col">Assignee</th>
							<th scope="col">Due date</th>
						</tr>
					</thead>
					<tbody>
						{tasks.map((task) => (
							<tr key={task.name}>
								<td>
									<Completion done={task.done} />
								</td>
								<th scope="row">
									<TaskName task={task} />
								</th>
								<td>
									<small>Assignee</small>
									{task.assignee && <Assignee person={task.assignee} size={portrait.inline} />}
								</td>
								<td>
									<small>Due date</small>
									{task.due}
								</td>
							</tr>
						))}
					</tbody>
				</table>
				{tasks.length === 0 && <span className={s.meta}>No items</span>}
			</div>
		</div>
	);
}

export function SlackCanvas({
	canvas,
	register = "native",
}: {
	canvas: CanvasInfo;
	register?: Register;
}) {
	const { title, emoji, access, collaborators, revision, heading, text, tasks, comment } = canvas;
	const compact = register === "compact";
	return (
		<div className={cn(s.root, s.stack, c.canvas, !compact && s.paper)} data-register={register}>
			<div className={cn(s.row, c.toolbar)}>
				<span className={cn(s.line, s.meta)}>
					<Canvas />
					Canvas
				</span>
				<span className={s.grow} />
				{collaborators?.map((person, index) => (
					<span key={index}>
						<Photo person={person} size={compact ? portrait.tiny : portrait.collaborator} />
						<span className={person.photo === undefined ? undefined : "sr-only"}>
							{person.name}
						</span>
					</span>
				))}
				{access && <span className={s.meta}>{access}</span>}
			</div>
			<div className={cn(s.stack, c.page)}>
				<div className={c.title}>
					{emoji !== undefined && <span>{emoji} </span>}
					{title}
				</div>
				{revision && (
					<div className={s.meta}>
						<HistoryIcon size={icon.meta} aria-hidden />
						{revision.time} · {revision.editor.name}
					</div>
				)}
				{heading !== undefined && <b>{heading}</b>}
				<div className={s.row}>
					<div className={s.grow} dir="auto">
						<RichText text={text} />
					</div>
					{comment && <MessageCircleIcon className={s.blue} size={icon.standard} aria-hidden />}
				</div>
				{tasks && <Tasks tasks={tasks} />}
				{comment && (
					<div className={cn(s.stack, c.comment)}>
						<div className={s.meta}>
							{comment.resolved ? (
								<>
									<CheckIcon size={icon.meta} aria-hidden />
									Resolved
								</>
							) : (
								"Comment"
							)}
						</div>
						<SlackMessage message={comment.message} register={register} />
					</div>
				)}
			</div>
		</div>
	);
}
