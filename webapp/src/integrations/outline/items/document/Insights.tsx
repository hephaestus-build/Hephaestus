import { Timestamp } from "@/integrations/outline/components/Timestamp";
import { Contributors, type Member } from "./Contributors";
import { DocumentStats } from "./DocumentStats";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function Insights({
	created,
	updated,
	now,
	contributors,
	stats,
}: {
	created: Date;
	updated: Date;
	now: number;
	contributors: readonly Member[];
	stats: { words: number; characters: number; paragraphs: number; minutes: number };
}) {
	return (
		<div className={styles.insights}>
			<strong>Source</strong>
			<p>
				Created <Timestamp at={created} now={now} format="absolute" />
			</p>
			<p>
				Last updated <Timestamp at={updated} now={now} format="long" />
			</p>
			{contributors.length > 0 && <Contributors title="Contributors" members={contributors} />}
			<DocumentStats stats={stats} />
		</div>
	);
}
