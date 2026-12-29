import { Avatar, type Person } from "@/integrations/outline/components/Avatar";
import { CaretDown, Group } from "@/integrations/outline/foundations/glyphs";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import styles from "@/integrations/outline/foundations/Colors.module.css";

type Access = "Can edit" | "View only" | "Owner" | "Manage";
export type Member =
	| {
			person: Person;
			role:
				| "Admin"
				| "Editor"
				| "Viewer"
				| "Guest"
				| Access
				| "Creator"
				| "Last edited"
				| "Previously edited"
				| "Currently editing"
				| "Currently viewing"
				| `Viewed ${string}`;
	  }
	| { group: string; role: Access };

export function Contributors({
	members,
	title,
	permissions = false,
}: {
	members: readonly Member[];
	title: string;
	permissions?: boolean;
}) {
	return (
		<div className={styles.people}>
			<strong>{title}</strong>
			{members.map((member) => (
				<div className={styles.member} key={"person" in member ? member.person.id : member.group}>
					{"person" in member ? (
						<>
							<Avatar person={member.person} />
							<bdi>{member.person.name}</bdi>
						</>
					) : (
						<>
							<span className={styles.group}>
								<Group size={iconSize.action} />
							</span>
							<bdi>{member.group}</bdi>
						</>
					)}
					<span className={styles.meta}>
						{member.role}
						{permissions && <CaretDown size={iconSize.disclosure} />}
					</span>
				</div>
			))}
		</div>
	);
}

export function Mention({ target }: { target: Person | { group: string } }) {
	return (
		<span className={styles.mention}>
			{"group" in target ? (
				<>
					<Group size={iconSize.metadata} />
					<bdi>@{target.group}</bdi>
				</>
			) : (
				<bdi>@{target.name}</bdi>
			)}
		</span>
	);
}
