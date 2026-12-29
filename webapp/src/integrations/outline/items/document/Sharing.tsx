import type { Book } from "@/integrations/outline/examples/CollectionTree";
import { Group, Link, Info } from "@/integrations/outline/foundations/glyphs";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import { OutlineCollectionIcon } from "./CollectionIcon";
import { Contributors, type Member } from "./Contributors";
import { PublicAccess, type PublicLink } from "./PublicAccess";
import styles from "@/integrations/outline/foundations/Colors.module.css";

interface Audience {
	collection?: Book;
	permission: "Can view" | "Can edit";
}
export function Sharing({
	members,
	access,
	audience,
}: {
	members: readonly Member[];
	access: PublicLink;
	audience?: Audience;
}) {
	return (
		<div className={styles.sharing}>
			<div className={styles.invitation}>
				<span>Add or invite…</span>
				<span role="img" aria-label="Copy link">
					<Link size={iconSize.action} />
				</span>
			</div>
			{audience && (
				<div className={styles.member}>
					{audience.collection ? <OutlineCollectionIcon {...audience.collection} /> : <Group />}
					<div className={styles.audience}>
						<bdi>{audience.collection?.name ?? "All members"}</bdi>
						<span>
							{audience.collection ? "Everyone in the collection" : "Everyone in the workspace"}
						</span>
					</div>
					<span className={styles.meta}>
						{audience.permission}
						<span
							role="img"
							aria-label={
								audience.collection
									? "Access inherited from collection"
									: "Access inherited from workspace"
							}
						>
							<Info size={iconSize.disclosure} />
						</span>
					</span>
				</div>
			)}
			{members.length > 0 && (
				<Contributors members={members} title="People and groups" permissions />
			)}
			<PublicAccess access={access} />
		</div>
	);
}
