import { EditorHeading } from "@/integrations/outline/components/EditorHeading";
import { DocumentPage, type PageDetails } from "./DocumentPage";
import {
	ChangePosition,
	RevisionDiff,
	RevisionHistory,
	type Change,
	type HistoryEntry,
} from "./RevisionHistory";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function CompareVersions({
	page,
	entries,
	selected,
	sections,
	current,
}: {
	current?: number;
	page: PageDetails;
	entries: readonly HistoryEntry[];
	selected: string;
	sections: readonly { heading: string; change: Change }[];
}) {
	// Outline visits deletions before insertions within the same change.
	const changes = sections.flatMap(({ change }, index) =>
		(["removed", "inserted"] as const)
			.filter((key) => change[key] !== "")
			.map((key) => ({ index, key })),
	);
	const selectedChange = current === undefined ? undefined : changes[current - 1];
	return (
		<div className={styles.split}>
			<div className={styles.stack}>
				<ChangePosition current={current} total={changes.length} />
				<DocumentPage page={page}>
					{sections.map((section, index) => (
						<div key={section.heading}>
							<EditorHeading level={2} title={section.heading} />
							<RevisionDiff
								change={section.change}
								focus={selectedChange?.index === index ? selectedChange.key : undefined}
							/>
						</div>
					))}
				</DocumentPage>
			</div>
			<RevisionHistory entries={entries} selected={selected} />
		</div>
	);
}
