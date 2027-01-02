import type { ReactNode } from "react";
import { documentStates } from "@/integrations/outline/artwork";
import { Badge } from "@/integrations/outline/components/Badge";
import { PageIcon, type Page } from "@/integrations/outline/examples/CollectionTree";
import { DocumentPath, type Book } from "@/integrations/outline/examples/DocumentPath";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import { DocumentNotice, type Deprecation, DocumentMeta, type DocumentChange } from "./DocumentRow";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export interface PageDetails extends Page {
	path: readonly string[];
	collection?: Book;
	change?: DocumentChange;
	comments?: number;
	viewers?: number;
	draft?: boolean;
	notice?: Deprecation;
}

export function DocumentPage({ page, children }: { page: PageDetails; children: ReactNode }) {
	return (
		<div className={styles.paper}>
			<div className={styles.row}>
				{page.path.length > 0 && <DocumentPath path={page.path} collection={page.collection} />}
				{page.draft === true && <Badge>{documentStates.DRAFT.label}</Badge>}
			</div>
			{page.notice && <DocumentNotice notice={page.notice} />}
			<h2 className={styles.pageTitle} dir="auto">
				{page.emoji !== undefined && <PageIcon page={page} size={iconSize.title} />}
				{page.title ? <bdi>{page.title}</bdi> : <span className={styles.muted}>Untitled</span>}
			</h2>
			{page.change && (
				<DocumentMeta
					change={page.change}
					viewers={page.draft === true ? undefined : page.viewers}
					comments={page.comments}
				/>
			)}
			<div className={styles.prose}>{children}</div>
		</div>
	);
}

export function Contents({
	sections,
}: {
	sections: readonly { level: 1 | 2 | 3 | 4; title: string; current?: boolean }[];
}) {
	return (
		<div className={styles.contents}>
			<strong>Contents</strong>
			{sections.map((section) => (
				<div
					key={section.title}
					style={{ "--indent": `${10 * (section.level - 1)}px` }}
					data-current={section.current}
				>
					<bdi>{section.title}</bdi>
				</div>
			))}
		</div>
	);
}
