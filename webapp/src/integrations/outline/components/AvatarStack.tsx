import { formatNumber } from "@/lib/numbers";
import { Avatar, type Person } from "./Avatar";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function AvatarStack({ people }: { people: readonly Person[] }) {
	return (
		<span className={styles.facepile} role="img" aria-label={people.map((p) => p.name).join(", ")}>
			{people.slice(0, 3).map((person) => (
				<Avatar key={person.id} person={person} />
			))}
			{people.length > 3 && (
				<span className={styles.avatar} data-color="slate" aria-hidden>
					+{formatNumber(people.length - 3)}
				</span>
			)}
		</span>
	);
}
