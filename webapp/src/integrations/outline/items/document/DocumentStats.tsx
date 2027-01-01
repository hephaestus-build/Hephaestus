import { formatNumber } from "@/lib/numbers";
import styles from "@/integrations/outline/foundations/Colors.module.css";

interface Count {
	words: number;
	characters: number;
}
export function DocumentStats({
	stats,
	selection,
}: {
	stats: Count & { paragraphs: number; minutes: number };
	selection?: Count;
}) {
	const { words, characters } = selection ?? stats;
	const suffix = selection ? " selected" : "";
	return (
		<div className={styles.stats}>
			<span>
				{formatNumber(words)} {words === 1 ? "word" : "words"}
				{suffix}
			</span>
			<span>
				{formatNumber(characters)} {characters === 1 ? "character" : "characters"}
				{suffix}
			</span>
			{!selection && (
				<>
					<span>
						{formatNumber(stats.paragraphs)} {stats.paragraphs === 1 ? "paragraph" : "paragraphs"}
					</span>
					{stats.minutes > 0 && <span>{formatNumber(stats.minutes)} minute read</span>}
				</>
			)}
		</div>
	);
}
