import type { Person } from "./Avatar";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function LiveSelection({ person, text }: { person: Person; text: string }) {
	return (
		<span className={styles.selection} data-color={person.color}>
			<span className={styles.cursor}>
				<bdi>{person.name.split(" ")[0]}</bdi>
			</span>
			{text}
		</span>
	);
}
