import type { ReactNode } from "react";
import { DocumentPath } from "@/integrations/outline/examples/DocumentPath";
import styles from "@/integrations/outline/foundations/Colors.module.css";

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
