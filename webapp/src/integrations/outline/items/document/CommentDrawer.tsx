import { Comments, type Thread } from "./CommentThread";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function CommentDrawer({
	threads,
	resolved = false,
}: {
	threads: readonly Thread[];
	resolved?: boolean;
}) {
	return (
		<div className={styles.drawer}>
			<Comments threads={threads} filter={resolved ? "Resolved" : "Order in doc"} />
		</div>
	);
}
