import { avatarSize } from "@/integrations/outline/foundations/tokens";
import { Avatar, type Person } from "./Avatar";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function Presence({
	person,
	status,
	size = "large",
}: {
	person: Person;
	status: "Editing" | "Viewing" | "Observing" | "Away";
	size?: keyof typeof avatarSize;
}) {
	return (
		<span
			aria-label={`${person.name}, ${status}`}
			role="img"
			className={styles.presence}
			data-color={person.color}
			data-status={status}
			style={{ "--ol-face": `${avatarSize[size]}px` }}
		>
			<Avatar person={person} />
		</span>
	);
}
