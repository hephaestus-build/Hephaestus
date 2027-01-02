import { Switch } from "@/integrations/outline/components/Switch";
import { TeamLogo } from "@/integrations/outline/examples/TeamLogo";
import { Calendar, QuestionMark } from "@/integrations/outline/foundations/glyphs";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import styles from "@/integrations/outline/foundations/Colors.module.css";

function Setting({ label, help, checked }: { label: string; help: string; checked: boolean }) {
	return (
		<div className={styles.setting}>
			<details>
				<summary>
					{label} <QuestionMark size={iconSize.metadata} />
				</summary>
				<p className={styles.muted}>{help}</p>
			</details>
			<Switch label={label} checked={checked} />
		</div>
	);
}

export function ShareSettings({
	title,
	icon,
	modified,
	contents,
	indexing,
	subscriptions,
	expires,
}: {
	title: string;
	icon?: string;
	modified: boolean;
	contents: boolean;
	indexing: boolean;
	subscriptions: boolean;
	expires?: string;
}) {
	return (
		<div className={styles.sharing}>
			<strong>Display settings</strong>
			<span className={styles.meta}>Customize how the published document is displayed</span>
			<div className={styles.identity}>
				<TeamLogo name={title} emoji={icon} />
				<div className={styles.input}>
					<span className="sr-only">Site title </span>
					<bdi>{title}</bdi>
				</div>
			</div>
			<Setting
				label="Show last modified"
				help="Show when someone last edited the page."
				checked={modified}
			/>
			<Setting
				label="Show table of contents"
				help="List the headings on the published page."
				checked={contents}
			/>
			<strong>Behavior</strong>
			<Setting
				label="Search engine indexing"
				help="Turn this off to discourage search engines from indexing the page."
				checked={indexing}
			/>
			<Setting
				label="Email subscriptions"
				help="Readers can subscribe to receive updates by email."
				checked={subscriptions}
			/>
			<div className={styles.setting}>
				<details>
					<summary>
						Expiration <QuestionMark size={iconSize.metadata} />
					</summary>
					<p className={styles.muted}>The public link stops working after this date.</p>
				</details>
				<span className={styles.row}>
					<Calendar size={iconSize.metadata} />
					{expires ?? "No expiry"}
				</span>
			</div>
		</div>
	);
}
