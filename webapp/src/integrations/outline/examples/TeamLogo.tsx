import { initial } from "@/integrations/outline/components/initial";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function TeamLogo({ name, emoji }: { name: string; emoji?: string }) {
	return (
		<span className={styles.teamLogo} aria-hidden>
			{emoji ?? initial(name)}
		</span>
	);
}
