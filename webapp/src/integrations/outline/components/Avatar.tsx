import { User } from "@/integrations/outline/foundations/glyphs";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import { initial } from "./initial";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export interface Person {
	id: string;
	name: string;
	color: "blue" | "green" | "pink" | "violet" | "orange" | "slate";
}

export function Avatar({ person }: { person: Person | null }) {
	return (
		<span aria-hidden className={styles.avatar} data-color={person?.color ?? "slate"}>
			{person ? initial(person.name) : <User size={iconSize.metadata} />}
		</span>
	);
}
