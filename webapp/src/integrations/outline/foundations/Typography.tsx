import { Code } from "@/integrations/outline/components/Code";
import { Highlight } from "@/integrations/outline/components/Highlight";
import { Text } from "@/integrations/outline/components/Text";
import { Timestamp } from "@/integrations/outline/components/Timestamp";
import { ReadingTime } from "@/integrations/outline/items/document/ReadingTime";
import { examples } from "./component-fixtures";
import { previous } from "./fixtures";
import { History } from "./glyphs";
import { Example, Guide } from "./Guide";
import { parts } from "./parts";
import { app, sources } from "./sources";
import { iconSize } from "./tokens";
import styles from "./Catalogue.module.css";

const types = [
	["xsmall", 13, 14, "Edited yesterday", "regular"],
	["small", 14, 16, "Add a comment", "regular"],
	["medium", 16, 18, "Board at East Quay", "regular"],
	["large", 18, 18, "The last ferry", "medium"],
	["xlarge", 26, 26, "River crossings", "bold"],
] as const;

export function Typography() {
	return (
		<Guide
			readings={[
				["Typography", parts.Text.source],
				["Editor", sources.style],
				["Dates", `${app}shared/utils/date.ts`],
			]}
		>
			<p>
				Outline uses the system sans serif font, with Inter and Segoe UI as fallbacks. Body text
				uses weight 400, commands use 500 and headings use 600. A page title uses 2.25 em with a
				line height of 1.25. The editor heading sizes are 28, 22, 18, 16, 15 and 15 px.
			</p>
			<Example part="Text" label="Desktop and phone sizes in pixels">
				<div className={styles.scale}>
					{types.map(([size, desktop, phone, label, weight]) => (
						<div key={size}>
							<code>
								{desktop} / {phone}
							</code>
							<Text size={size} weight={weight}>
								{label}
							</Text>
						</div>
					))}
				</div>
				<Text>
					Be at gate <Code text="E2" /> by <Highlight>21:40</Highlight>. The boat leaves at 21:45.
				</Text>
			</Example>
			<h3>Words and time</h3>
			<p>
				Use “Post” to start a thread and “Reply” to continue it. The menu for a resolved thread says
				“Mark as unresolved”. An excerpt keeps the original text. A highlight requires one exact
				match for the supplied quote.
			</p>
			<Example part="Timestamp" label="Short activity time, revision time and reading estimate">
				<Text size="small" tone="secondary">
					Mira Vale updated this page <Timestamp {...examples.Timestamp} />
				</Text>
				<div className={styles.actions}>
					<History size={iconSize.metadata} />
					{previous.time}
				</div>
				<ReadingTime minutes={64} />
			</Example>
		</Guide>
	);
}
