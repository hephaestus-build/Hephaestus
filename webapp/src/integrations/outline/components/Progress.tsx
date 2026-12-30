import { formatNumber } from "@/lib/numbers";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function Progress({ label, value }: { label: string; value?: number }) {
	const percent = value === undefined ? undefined : Math.min(100, Math.max(0, value));
	return (
		<div className={styles.progress}>
			<span
				role="progressbar"
				aria-label={label}
				aria-valuenow={percent}
				style={{ "--completed": percent === undefined ? undefined : `${percent}%` }}
			/>
			<span>
				{label} {percent !== undefined && `${formatNumber(percent)}%`}
			</span>
		</div>
	);
}
