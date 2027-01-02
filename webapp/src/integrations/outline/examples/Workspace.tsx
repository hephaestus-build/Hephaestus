import type { ComponentProps } from "react";
import type { Person } from "@/integrations/outline/components/Avatar";
import { Code } from "@/integrations/outline/components/Code";
import { EditorHeading } from "@/integrations/outline/components/EditorHeading";
import { DocumentPage, type PageDetails } from "@/integrations/outline/items/document/DocumentPage";
import { DocumentStats } from "@/integrations/outline/items/document/DocumentStats";
import { DataTable, TodoList, Notice } from "@/integrations/outline/items/document/EditorBlocks";
import { PageTools } from "@/integrations/outline/items/document/EditorChrome";
import { WorkspaceSidebar } from "./CollectionTree";
import styles from "@/integrations/outline/foundations/Colors.module.css";

interface WorkspaceProps {
	sidebar: ComponentProps<typeof WorkspaceSidebar>;
	editors: readonly Person[];
	page: PageDetails;
	heading: string;
	intro: string;
	table: ComponentProps<typeof DataTable>;
	tasks: ComponentProps<typeof TodoList>["items"];
	tip: string;
	code: string;
	stats: ComponentProps<typeof DocumentStats>["stats"];
}
export function Workspace({
	sidebar,
	editors,
	page,
	heading,
	intro,
	table,
	tasks,
	tip,
	code,
	stats,
}: WorkspaceProps) {
	return (
		<div className={styles.shell}>
			<WorkspaceSidebar {...sidebar} />
			<div className={styles.stack}>
				<PageTools mode={page.draft === true ? "draft" : "editing"} editors={editors} />
				<DocumentPage page={page}>
					<EditorHeading level={2} title={heading} />
					<p>{intro}</p>
					<DataTable {...table} />
					<Notice type="tip">{tip}</Notice>
					<p>
						Stop code <Code text={code} />
					</p>
					<TodoList items={tasks} />
				</DocumentPage>
				<DocumentStats stats={stats} />
			</div>
		</div>
	);
}
