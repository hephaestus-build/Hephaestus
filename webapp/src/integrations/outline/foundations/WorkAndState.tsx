import { Surface } from "@/integrations/outline/components/Surface";
import { DocumentRow, DocumentStatus } from "@/integrations/outline/items/document/DocumentRow";
import { ReviewFrame } from "@/stories/ReviewFrame";
import { examples } from "./component-fixtures";
import { parts } from "./parts";
import { sources } from "./sources";
import styles from "./Catalogue.module.css";

import { Guide, Example } from "./Guide";

export function WorkAndState() {
	return (
		<Guide
			readings={[
				["Sharing", sources.sharing],
				["Comments", sources.comments],
				["Revision history", sources.history],
			]}
		>
			<p>
				A document belongs to a collection and can have a parent document. Keep the title and
				location together. An active document can still have an unknown publication state. Use
				“Published” only when Outline reports publication.
			</p>
			<ReviewFrame id={parts.Row.id} label="A recent document at native and compact sizes">
				<div className={styles.sample}>
					{(["native", "compact"] as const).map((register) => (
						<Surface key={register} register={register}>
							<DocumentRow {...examples.Row} />
						</Surface>
					))}
				</div>
			</ReviewFrame>
			<Example part="DocumentStatus" label="Document lifecycle">
				<div className={styles.actions}>
					{(["DRAFT", "PUBLISHED", "ACTIVE", "ARCHIVED", "DELETED", "UNKNOWN"] as const).map(
						(state) => (
							<DocumentStatus key={state} state={state} />
						),
					)}
				</div>
			</Example>
		</Guide>
	);
}
