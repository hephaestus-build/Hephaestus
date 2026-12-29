import type { ReactNode } from "react";
import { Badge } from "@/integrations/outline/components/Badge";
import { DocumentPath, PageIcon, type Page } from "@/integrations/outline/examples/CollectionTree";
import { Clock, Comment, Done, More, Starred } from "@/integrations/outline/foundations/glyphs";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import { documentStates } from "@/integrations/outline/integration";
import { formatNumber } from "@/lib/numbers";
import { ReadingTime } from "./ReadingTime";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export type DocumentState = keyof typeof documentStates;
export function DocumentStatus({ state }: { state: DocumentState }) {
	const { label, icon: Icon, ink } = documentStates[state];
	return (
		<span className={styles.row}>
			<Icon className={ink} size={iconSize.action} />
			<span className={ink}>{label}</span>
		</span>
	);
}

export interface DocumentChange {
	actor: string;
	action: "created" | "updated" | "published" | "archived" | "deleted";
	time: string;
}

export function Byline({ change, collection }: { change: DocumentChange; collection?: string }) {
	return (
		<span>
			<bdi>{change.actor}</bdi> {change.action} {change.time}
			{collection !== undefined && (
				<span className={styles.bylinePlace}>
					{" "}
					in{" "}
					<strong>
						<bdi>{collection}</bdi>
					</strong>
				</span>
			)}
		</span>
	);
}

export function TaskCount({ completed, total }: { completed: number; total: number }) {
	if (total <= 0) {
		return null;
	}
	const count = formatNumber(total);
	const tasks = total === 1 ? "task" : "tasks";
	const done = completed === total;
	let label = `${count} ${tasks}`;
	if (done) {
		label += " done";
	} else if (completed > 0) {
		label = `${formatNumber(completed)} of ${count} tasks`;
	}
	return (
		<span className={styles.row}>
			{done ? (
				<Done size={iconSize.action} className={styles.link} />
			) : (
				<svg
					aria-hidden
					width={iconSize.disclosure}
					height={iconSize.disclosure}
					viewBox="0 0 16 16"
					fill="none"
					strokeWidth="2.5"
				>
					<circle cx="8" cy="8" r="5.5" stroke="var(--ol-line)" />
					<circle
						cx="8"
						cy="8"
						r="5.5"
						stroke="var(--ol-accent)"
						pathLength="100"
						strokeDasharray={`${(100 * completed) / total} 100`}
						transform="rotate(-90 8 8)"
					/>
				</svg>
			)}
			<span className={styles.taskLabel}>{label}</span>
			<span className={styles.taskFraction} aria-hidden>
				{formatNumber(completed)}/{count}
			</span>
		</span>
	);
}

export function DocumentMeta({
	change,
	comments,
	viewers,
}: {
	change: DocumentChange;
	comments?: number;
	viewers?: number;
}) {
	return (
		<div className={styles.meta}>
			<Byline change={change} />
			{comments !== undefined && (
				<span className={styles.row}>
					<Comment size={iconSize.metadata} />
					{comments === 0
						? "Comment"
						: `${formatNumber(comments)} ${comments === 1 ? "comment" : "comments"}`}
				</span>
			)}
			{viewers !== undefined && viewers > 0 && (
				<span>Viewed by {viewers === 1 ? "only you" : `${formatNumber(viewers)} people`}</span>
			)}
		</div>
	);
}

export type DocumentSummary = Page & {
	collection?: string;
	change?: DocumentChange;
	draft?: boolean;
	starred?: boolean;
	tasks?: { completed: number; total: number };
	nested?: number;
	viewed?: string;
	summary?: string;
};

export function DocumentRow({ item }: { item: DocumentSummary }) {
	return (
		<div className={styles.documentRow}>
			<PageIcon page={item} />
			<div className={styles.details}>
				<div className={styles.row}>
					<strong className={styles.listTitle} title={item.title || "Untitled"}>
						<bdi>{item.title || "Untitled"}</bdi>
					</strong>
					{item.draft === true && <Badge>{documentStates.DRAFT.label}</Badge>}
					{item.starred === true && (
						<span className={styles.star} role="img" aria-label="Starred">
							<Starred size={iconSize.action} />
						</span>
					)}
				</div>
				{item.summary !== undefined && <p dir="auto">{item.summary}</p>}
				<div className={styles.meta} role="group" aria-label="Document details">
					{item.change ? (
						<Byline change={item.change} collection={item.collection} />
					) : (
						item.collection !== undefined && <bdi>{item.collection}</bdi>
					)}
					{item.nested !== undefined && item.nested > 0 && (
						<span className={styles.nested}>
							{formatNumber(item.nested)} nested {item.nested === 1 ? "document" : "documents"}
						</span>
					)}
					{item.viewed !== undefined && <span className={styles.viewed}>{item.viewed}</span>}
					{item.tasks && <TaskCount {...item.tasks} />}
				</div>
			</div>
			<More className={styles.moreActions} size={iconSize.inline} />
		</div>
	);
}

export type CardProps = { page: Page } & (
	| { time: string; minutes?: never }
	| { minutes: number; time?: never }
);
export function DocumentCard({ page, time, minutes }: CardProps) {
	return (
		<div className={styles.fold}>
			<span className={styles.tile}>
				<PageIcon page={page} size={iconSize.card} />
			</span>
			<div>
				<strong dir="auto" title={page.title}>
					{page.title}
				</strong>
				<span className={styles.meta}>
					{minutes === undefined ? (
						<span className={styles.row}>
							<Clock size={iconSize.metadata} />
							{time}
						</span>
					) : (
						<ReadingTime minutes={minutes} />
					)}
				</span>
			</div>
		</div>
	);
}

export function DocumentPreview({
	page,
	path,
	activity,
	children,
}: {
	page: { title?: string; summary?: string };
	path: readonly string[];
	activity?: string;
	children?: ReactNode;
}) {
	return (
		<div className={styles.preview}>
			{path.length > 0 && <DocumentPath path={path} />}
			{page.title !== undefined && <h2 dir="auto">{page.title}</h2>}
			{activity !== undefined && <span className={styles.meta}>{activity}</span>}
			{children}
			{page.summary !== undefined && <p dir="auto">{page.summary}</p>}
		</div>
	);
}

export type Deprecation = { actor: string; time: string; reason?: string } & (
	| { state: "ARCHIVED" }
	| { state: "DELETED"; daysLeft: number }
);

export function DocumentNotice({ notice }: { notice: Deprecation }) {
	const { icon: Icon, label } = documentStates[notice.state];
	return (
		<div className={styles.deprecation}>
			<Icon />
			<div>
				<strong>
					{label} by <bdi>{notice.actor}</bdi> {notice.time}
				</strong>
				{notice.state === "DELETED" && (
					<p>
						This document will be permanently deleted in {formatNumber(notice.daysLeft)}{" "}
						{notice.daysLeft === 1 ? "day" : "days"} unless restored.
					</p>
				)}
				{notice.reason !== undefined && <p dir="auto">{notice.reason}</p>}
			</div>
		</div>
	);
}
