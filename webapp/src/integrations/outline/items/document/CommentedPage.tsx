import type { ReactNode } from "react";
import type { Person } from "@/integrations/outline/components/Avatar";
import { EditorHeading } from "@/integrations/outline/components/EditorHeading";
import { Comments, type Thread, unresolvedCount } from "./CommentThread";
import { DocumentPage, type PageDetails } from "./DocumentPage";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export function CommentedPage({
	page,
	heading,
	thread,
	paragraph,
	reply,
}: {
	reply?: { person: Person; text: string };
	page: PageDetails;
	heading: string;
	thread: Thread;
	paragraph: ReactNode;
}) {
	return (
		<div className={styles.split}>
			<DocumentPage page={{ ...page, comments: unresolvedCount([thread]) }}>
				<EditorHeading level={2} title={heading} />
				{thread.anchor !== undefined && (
					<p>
						{thread.resolution ? (
							thread.anchor
						) : (
							<span className={styles.commentMark} data-focus="true">
								{thread.anchor}
							</span>
						)}
					</p>
				)}
				{typeof paragraph === "string" ? <p>{paragraph}</p> : paragraph}
			</DocumentPage>
			<Comments
				reply={reply}
				threads={[thread]}
				filter={thread.resolution ? "Resolved" : "Order in doc"}
			/>
		</div>
	);
}
