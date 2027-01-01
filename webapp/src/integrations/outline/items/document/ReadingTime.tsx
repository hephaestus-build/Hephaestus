import { Eye } from "@/integrations/outline/foundations/glyphs";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import { formatNumber } from "@/lib/numbers";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function ReadingTime({ minutes }: { minutes: number }) {
	if (minutes <= 0) {
		return null;
	}
	const hours = Math.floor(minutes / 60);
	const rest = minutes % 60;
	const length = [
		hours > 0 ? `${formatNumber(hours)}h` : "",
		rest > 0 ? `${formatNumber(rest)}m` : "",
	]
		.filter((value) => value !== "")
		.join(" ");
	return (
		<span className={styles.row}>
			<Eye size={iconSize.metadata} />
			{length} read
		</span>
	);
}
