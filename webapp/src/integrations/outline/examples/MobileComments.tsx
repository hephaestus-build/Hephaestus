import { CommentDrawer } from "@/integrations/outline/items/document/CommentDrawer";
import { type Thread, unresolvedCount } from "@/integrations/outline/items/document/CommentThread";
import { DocumentPage, type PageDetails } from "@/integrations/outline/items/document/DocumentPage";
import { PageTools } from "@/integrations/outline/items/document/EditorChrome";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function MobileComments({
	page,
	threads,
	resolved,
	paragraph,
}: {
	page: PageDetails;
	threads: readonly Thread[];
	resolved: boolean;
	paragraph: string;
}) {
	return (
		<div className={styles.phone}>
			<div className={styles.underlay}>
				<PageTools mode="mobile" />
				<DocumentPage page={{ ...page, comments: unresolvedCount(threads) }}>
					<p>{paragraph}</p>
				</DocumentPage>
			</div>
			<CommentDrawer threads={threads} resolved={resolved} />
		</div>
	);
}
