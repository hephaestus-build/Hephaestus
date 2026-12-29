import type { ReactNode } from "react";
import { Badge } from "@/integrations/outline/components/Badge";
import { Placeholder } from "@/integrations/outline/components/Placeholder";
import {
	Collapsed,
	Checkmark,
	Done,
	Info,
	Warning,
	Starred,
	Attachment,
} from "@/integrations/outline/foundations/glyphs";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export const notices = {
	info: { icon: Info, label: "Info notice" },
	tip: { icon: Starred, label: "Tip notice" },
	warning: { icon: Warning, label: "Warning notice" },
	success: { icon: Done, label: "Success notice" },
};

export function Notice({ type, children }: { type: keyof typeof notices; children: ReactNode }) {
	const { icon: Icon, label } = notices[type];
	return (
		<div className={styles.notice} data-type={type}>
			<Icon />
			<span>
				<span className="sr-only">{label}. </span>
				{children}
			</span>
		</div>
	);
}

export function TodoList({ items }: { items: readonly { text: string; done: boolean }[] }) {
	return (
		<ul className={styles.tasks}>
			{items.map((item) => (
				<li key={item.text} data-done={item.done}>
					<span className={styles.box} role="img" aria-label={item.done ? "Done" : "To do"}>
						{item.done && <Checkmark size={iconSize.disclosure} />}
					</span>
					<span dir="auto">{item.text}</span>
				</li>
			))}
		</ul>
	);
}

export function ToggleBlock({
	title,
	body,
	expanded = true,
}: {
	title: string;
	body: string;
	expanded?: boolean;
}) {
	return (
		<details className={styles.toggle} open={expanded}>
			<summary>
				<Collapsed size={iconSize.action} className={styles.caret} />
				<strong>{title}</strong>
			</summary>
			<p dir="auto">{body}</p>
		</details>
	);
}

export function FileAttachment({ name, size }: { name: string; size: string }) {
	return (
		<div className={styles.attachment}>
			<Attachment />
			<div>
				<strong dir="auto">{name}</strong>
				<span className={styles.meta}>{size}</span>
			</div>
		</div>
	);
}

export function DataTable({
	headings,
	rows,
}: {
	headings: readonly string[];
	rows: readonly (readonly string[])[];
}) {
	return (
		<table className={styles.table}>
			<thead>
				<tr>
					{headings.map((title) => (
						<th key={title} scope="col">
							{title}
						</th>
					))}
				</tr>
			</thead>
			<tbody>
				{rows.map((row, index) => (
					<tr key={index}>
						{row.map((cell, column) => (
							<td key={column} dir="auto">
								{cell}
							</td>
						))}
					</tr>
				))}
			</tbody>
		</table>
	);
}

export function Template({
	title,
	scope,
	draft,
	fields,
}: {
	title: string;
	scope: string;
	draft?: boolean;
	fields: readonly { label: string; placeholder: string }[];
}) {
	return (
		<div className={styles.template}>
			<div className={styles.between}>
				<strong>{title}</strong>
				{draft === true && <Badge>Draft</Badge>}
			</div>
			<div className={styles.meta}>Visibility · {scope}</div>
			<p>
				{"{date}"} · {"{author}"}
			</p>
			{fields.map((field) => (
				<p key={field.label}>
					<strong>{field.label} </strong>
					<Placeholder label={field.placeholder} />
				</p>
			))}
		</div>
	);
}
